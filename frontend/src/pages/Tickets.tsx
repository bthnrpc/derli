import { FilterBox, groupBy } from '../filter';
import { ExtraCard, useExtraFields } from './Extra';
import { isClosed, usePlace, waitingDays, whereIs, WorkshopBadges, WorkshopCard, workshopPage } from './Workshop';
import { Fragment, useState } from 'react';
import { useDrag } from '../drag';
import { Avatar } from '../inline';
import { Dropdown, PickButton } from '../select';
import { Link, useNavigate, useParams, useSearchParams } from 'react-router-dom';
import { api, type DeviceOption, type Me, type Option, type ProductOption, type Settings, type TicketDetail, type TicketRow, useDebounced, useDefs, useGet, usePage, useSend, may, isOffice } from '../api';
import { toast } from '../toast';
import { day, duration, L, money, num, T, today } from '../format';
import { Card, type Column, ConfirmButton, FormPage, Loaded, Page, type Paged, Picker, Row, Search, Table, Tabs, usePeriod, useSort, useSub } from '../ui';
import { TicketKnowledge } from './Knowledge';
import { DocUnitsCard } from './Units';
import { PlanForm, PlanLine } from './Planning';
import { RecordSide } from './Collab';
import { CATEGORY, StateBadge, useTicketStates } from './ticketStates';

export const isOpen = (t: TicketRow) => t.status !== 'COMPLETED' && t.status !== 'CANCELLED';
export const TicketItem = ({ t }: { t: TicketRow }) => (
  <Row to={`/servis/${t.id}`} title={t.customerTitle} sub={<><span className="clamp">{t.complaint}</span>{[t.deviceLabel ?? t.itemName, t.technicianName ?? 'Atanmamış'].filter(Boolean).join(', ')}</>}
    right={<><StateBadge t={t} />{t.priority === 'URGENT' && <span className="badge red">Acil</span>}</>} />
);
const date = (iso: string) => day(new Date(iso).toLocaleDateString('sv-SE'));

/** Hazır süzgeçler: işin durumundan ve cihazın yerinden bağımsız, sık bakılan listeler. Durum ve yer süzgeçleri ayrıdır ve tanımlardan kendiliğinden oluşur. */
type Filter = 'ACTIVE' | 'MINE' | 'URGENT' | 'UNASSIGNED' | 'QUOTE' | 'TO_INVOICE' | 'ALL';
const FILTERS: [Filter, string, (t: TicketRow, me: Me) => boolean][] = [
  ['ACTIVE', 'Açık kayıtlar', isOpen], ['MINE', 'Benim', (t, me) => isOpen(t) && t.technicianId === me.id], ['URGENT', 'Acil', (t) => isOpen(t) && t.priority === 'URGENT'],
  ['UNASSIGNED', 'Atanmamış', (t) => isOpen(t) && !t.technicianId], ['QUOTE', 'Teklif onayı bekliyor', (t) => isOpen(t) && t.quoteStatus === 'WAITING'],
  ['TO_INVOICE', 'Fatura bekliyor', (t) => t.toInvoice], ['ALL', 'Tümü', () => true],
];
/** Cihazın yeri. Yeni bir yer eklenirse (Ticket.Custody) buraya da eklenir; süzgeç, gruplama ve sayılar bu listeden çıkar. */
export const WHERE: [TicketRow['custody'], string][] = [['CUSTOMER', 'Müşteride'], ['WORKSHOP', 'Atölyede'], ['EXTERNAL', 'Dış serviste'], ['DELIVERED', 'Teslim edildi']];
const whereName = (t: TicketRow) => WHERE.find(([k]) => k === t.custody)?.[1] ?? '';

interface TicketFacets { presets: Record<string, number>; states: Record<string, number>; where: Record<string, number>; groups?: Record<string, number> }

/** Servis kayıtları: arama, süzgeç, sıralama ve gruplama sunucuda yapılır, kayıtlar sayfa sayfa gelir. Pano açık işleri gösterir. */
export function Tickets({ me }: { me: Me }) {
  const [params, setParams] = useSearchParams();
  const [q, setQ] = useState(() => new URLSearchParams(window.location.search).get('q') ?? ''); // adresteki arama: soruyla sor kutusu listeyi aranmış açar
  const [tech, setTech] = useState('');
  const [type, setType] = useState('');
  const [by, setBy] = useState('');
  const [period, , periodExtra, range] = usePeriod();
  const types = useDefs('TICKET_TYPE');
  const board = params.get('g') === 'pano';
  const office = isOffice(me);
  const filters = FILTERS.filter(([k]) => (k !== 'TO_INVOICE' || (may(me, 'servis.ucret') && me.modules.includes('satis'))));
  const current = (params.get('f') ?? 'ACTIVE') as Filter;
  const set = (k: string, v: string) => setParams((p) => { p.set(k, v); return p; }, { replace: true });
  const extra = useExtraFields('TICKET', office);
  const faults = useDefs('FAULT_GROUP');
  const [fault, setFault] = useState('');
  const states = useTicketStates();
  const [state, setState] = useState('');
  const [where, setWhere] = useState('');
  const sorting = useSort();
  const techs = useGet<Option[]>('/lookup/technicians', may(me, 'servis.hepsi')).data ?? [];
  const common = { q: useDebounced(q), where, tech, type, fault, ...range };
  // Pano açık işleri ve bizdeki cihazları gösterir; liste seçili süzgeçle sayfa sayfa gelir
  const page = usePage<TicketRow, TicketFacets>('/tickets/page', board ? { ...common, active: true } : { ...common, f: current, state, group: by, ...sorting.params, ...extra.params }, { size: board ? 500 : 50 });
  const f = page.facets;
  // Durum ya da yer seçilince "Açık kayıtlar" süzgeci kapanmış kayıtları saklamasın
  const widen = (apply: (v: string) => void) => (v: string) => { apply(v); if (v && current === 'ACTIVE') set('f', 'ALL'); };
  const raw = (t: TicketRow) => extra.rawOf(by, t.id, page.extras) ?? (by === 'state' ? String(t.stateId ?? '') : by === 'where' ? t.custody : by === 'tech' ? String(t.technicianId ?? '') : by === 'fault' ? String(t.faultGroupId ?? '') : String(t.customerId));
  return (
    <Page title="Servis kayıtları" views={{ value: board ? 'pano' : 'liste', onChange: (v: string) => set('g', v), options: [['liste', 'Liste'], ['pano', 'Pano']] }} action={<Link className="btn primary small" to="/servis/yeni">Yeni kayıt</Link>}>
      <FilterBox q={q} onQ={setQ} placeholder="Müşteri, cihaz, seri no, arıza ara" groups={[!board && { label: 'Hazır süzgeç', value: current, onChange: (v: string) => set('f', v), base: 'ALL', options: filters.map(([k, l]): [string, string, number?] => [k, l, k === 'ALL' ? undefined : f?.presets[k]]) },
        !board && { label: 'Durum', value: state, onChange: widen(setState), options: [['', 'Tüm durumlar'], ...states.states.filter((x) => x.active || f?.states[x.id]).map((x): [string, string, number?] => [String(x.id), x.name, f?.states[x.id] ?? 0])] },
        { label: 'Cihaz nerede', value: where, onChange: widen(setWhere), options: [['', 'Her yerde'], ...WHERE.map(([k, l]): [string, string, number?] => [k, l, f?.where[k] ?? 0])] },
        may(me, 'servis.hepsi') && { label: 'Teknisyen', value: tech, onChange: setTech, options: [['', 'Tüm teknisyenler'], ...techs.map((x): [string, string] => [String(x.id), x.label]), ['0', 'Atanmamış']] },
        { label: 'Tür', value: type, onChange: setType, options: [['', 'Tüm türler'], ...types.all.map((d): [string, string] => [String(d.id), d.name])] }, { label: 'Arıza grubu', value: fault, onChange: setFault, options: [['', 'Tüm arızalar'], ...faults.all.map((d): [string, string] => [String(d.id), d.name]), ['0', 'Grubu seçilmemiş']] }, period, ...(board ? [] : extra.groups), !board && groupBy(by, setBy, [['state', 'Duruma göre'], ['where', 'Cihazın yerine göre'], ['tech', 'Teknisyene göre'], ['customer', 'Müşteriye göre'], ['fault', 'Arıza grubuna göre'], ...extra.groupOptions])]}>{periodExtra}</FilterBox>
      <Loaded q={page.q}>{() => (board ? <><Board rows={page.rows} />{page.total > page.rows.length && <p className="muted">Panoda en yeni {page.rows.length} açık iş gösteriliyor; toplam {page.total}. Daraltmak için arama ya da süzgeç kullanın.</p>}</>
        : <TicketTable rows={page.rows} csv="servis-kayitlari" paged={{ ...page, sort: sorting.sort, onSort: sorting.setSort, groupCount: by ? (t) => f?.groups?.[raw(t)] : undefined }}
          group={!by ? undefined : (t) => extra.groupOf(by, t.id, page.extras) ?? (by === 'state' ? states.name(t) : by === 'where' ? whereName(t) : by === 'tech' ? t.technicianName ?? 'Atanmamış' : by === 'fault' ? (t.faultGroupId ? faults.name(t.faultGroupId) : 'Grubu seçilmemiş') : t.customerTitle)} />)}</Loaded>
    </Page>
  );
}

/** Bizdeki ve yoldaki bütün cihazlar, bulunduğu aşamaya göre. */
export function Workshop() {
  const [q, setQ] = useState('');
  // Yalnızca açık işler ve bizdeki cihazlar istenir; arama sunucuda yapılır
  const list = usePage<TicketRow>('/tickets/page', { active: true, q: useDebounced(q) }, { size: 500 });
  const [params, setParams] = useSearchParams();
  const view = params.get('g') === 'asama' ? 'asama' : 'yer';
  const stages = useDefs('WORKSHOP_STAGE');
  const send = useSend('Aşama değişti');
  const rows = list.rows;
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
      {view === 'asama' && <Loaded q={list.q}>{() => <div className="board workshop">{([[0, 'Aşama seçilmemiş'], ...stages.active.map((d): [number, string] => [d.id, d.name])] as [number, string][]).map(([sid, name]) => {
        const items = inShop.filter((t) => (t.stageId ?? 0) === sid).sort((a, b) => (a.promisedOn ?? '9').localeCompare(b.promisedOn ?? '9') || a.id - b.id);
        return <section key={sid} className={drag.active === sid ? 'lane blue over' : sid ? 'lane blue' : 'lane'} {...drag.lane(sid, false)}><h2>{name}<span>{items.length}</span></h2>
          {items.map((t) => <Link key={t.id} to={`/servis/${t.id}`} className="ticket" {...drag.card(t.id)}><b>{t.deviceLabel ?? t.itemName ?? 'Cihaz yazılmamış'}</b><span>{t.customerTitle}</span>
            <span className="flags">{t.priority === 'URGENT' && <span className="badge red">Acil</span>}{t.status === 'WAITING_PART' && <span className="badge red">Parça bekliyor</span>}{t.promisedOn && <span className={`badge ${t.promisedOn < today() ? 'red' : 'gray'}`}>Söz: {day(t.promisedOn)}</span>}</span>
            <span className="ticket-foot"><small>{[t.no, t.shelf && `Yeri: ${t.shelf}`].filter(Boolean).join(', ')}</small><Avatar name={t.technicianName} /></span></Link>)}
          {!items.length && <p className="lane-empty">Yok</p>}</section>;
      })}</div>}</Loaded>}
      {view === 'asama' && <p className="muted">Kartı sürükleyip başka aşamaya bırakın. Aşamaları Ayarlar, Teknik servis bölümünden tanımlarsınız.</p>}
      {view === 'yer' && <Loaded q={list.q}>{() => <div className="board workshop">{lanes.map(([name, tone, test]) => {
        const items = rows.filter(test).sort((a, b) => (a.promisedOn ?? '9').localeCompare(b.promisedOn ?? '9') || a.id - b.id);
        return <section key={name} className={`lane ${tone}`}><h2>{name}<span>{items.length}</span></h2>{items.map((t) => <Link key={t.id} to={`/servis/${t.id}`} className="ticket"><b>{t.deviceLabel ?? t.itemName ?? 'Cihaz yazılmamış'}</b><span>{t.customerTitle}</span>
          <span className="flags">{t.priority === 'URGENT' && <span className="badge red">Acil</span>}{t.status === 'WAITING_PART' && <span className="badge red">Parça bekliyor</span>}{t.promisedOn && isOpen(t) && <span className={`badge ${t.promisedOn < today() ? 'red' : 'gray'}`}>Söz: {day(t.promisedOn)}</span>}{isClosed(t) && waitingDays(t) > 0 && <span className="badge amber">{waitingDays(t)} gündür bekliyor</span>}</span>
          <span className="ticket-foot"><small>{[t.no, t.shelf && `Yeri: ${t.shelf}`].filter(Boolean).join(', ')}</small><Avatar name={t.technicianName} /></span></Link>)}</section>;
      })}</div>}</Loaded>}
    </Page>
  );
}

export function TicketTable({ rows, csv, hideCustomer, group, paged }: { rows: TicketRow[]; csv?: string; hideCustomer?: boolean; group?: (t: TicketRow) => string; paged?: Paged<TicketRow> }) {
  const types = useDefs('TICKET_TYPE');
  const columns: Column<TicketRow>[] = [
    { head: 'No', cell: (t) => t.no, text: (t) => t.no, sort: (t) => t.no, sortKey: 'no' },
    ...(hideCustomer ? [] : [{ head: 'Müşteri', cell: (t: TicketRow) => t.customerTitle, text: (t: TicketRow) => t.customerTitle, sort: (t: TicketRow) => t.customerTitle, sortKey: 'customer' }]),
    { head: 'Arıza / iş', cell: (t) => <>{t.complaint.length > 70 ? `${t.complaint.slice(0, 70)}…` : t.complaint}<small>{t.deviceLabel ?? t.itemName}</small></>, text: (t) => `${t.complaint} (${t.deviceLabel ?? 'cihazsız'})` },
    { head: 'Tür', cell: (t) => types.name(t.typeId), text: (t) => types.name(t.typeId), sort: (t) => types.name(t.typeId), sortKey: 'type' },
    { head: 'Teknisyen', cell: (t) => t.technicianName ?? <span className="neg">Atanmamış</span>, text: (t) => t.technicianName ?? '', sort: (t) => t.technicianName ?? '', sortKey: 'tech' },
    { head: 'Açılış', cell: (t) => date(t.openedAt), text: (t) => date(t.openedAt), sort: (t) => t.openedAt, sortKey: 'opened' },
    { head: 'Durum', cell: (t) => <><StateBadge t={t} /> {t.priority === 'URGENT' && <span className="badge red">Acil</span>} <WorkshopBadges t={t} /></>, text: (t) => [L.ticketStatus[t.status][0], whereIs(t)?.[0]].filter(Boolean).join(', '), sort: (t) => t.status, sortKey: 'status' },
  ];
  return <Table rows={rows} columns={columns} rowKey={(t) => t.id} to={(t) => `/servis/${t.id}`} csv={csv} group={group} paged={paged} empty="Bu listede servis kaydı yok."
    phone={(t) => ({ title: hideCustomer ? t.no : t.customerTitle, sub: <><span className="clamp">{t.complaint}</span>{[t.deviceLabel ?? t.itemName, t.technicianName ?? 'Atanmamış'].filter(Boolean).join(', ')}</>, right: <><StateBadge t={t} />{t.priority === 'URGENT' && <span className="badge red">Acil</span>}<WorkshopBadges t={t} /></> })} />;
}

/** Kartı sürükleyip durum değiştirme. Tamamlama, yapılan iş yazılacağı için kaydın içinden yapılır. */
function Board({ rows }: { rows: TicketRow[] }) {
  const send = useSend('Durum değişti');
  const navigate = useNavigate();
  // Sütunlar Ayarlar'da tanımlı durumlardan oluşur; yeni durum eklenince pano kendiliğinden genişler
  const states = useTicketStates();
  const lanes: [number, string][] = states.states.filter((x) => x.active && x.category !== 'CANCELLED').map((x) => [x.id, CATEGORY[x.category][1]]);
  const drag = useDrag<number>((id, sid) => {
    const t = rows.find((x) => x.id === id);
    const to = states.states.find((x) => x.id === sid);
    if (!t || !to || t.stateId === sid) return;
    if (to.category === 'COMPLETED') navigate(`/servis/${t.id}?s=tamamla:${sid}`);
    else send.mutate({ path: `/tickets/${t.id}/state`, method: 'PUT', body: { stateId: sid } });
  });
  return (
    <div className="board">
      {lanes.map(([s, tone]) => {
        const items = rows.filter((t) => t.stateId === s).slice(0, 40);
        return (
          <section key={s} className={drag.active === s ? `lane ${tone} over` : `lane ${tone}`} {...drag.lane(s, false)}>
            <h2>{states.states.find((x) => x.id === s)?.name}<span>{rows.filter((t) => t.stateId === s).length}</span></h2>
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
  // Aynı ziyarette bakılacak diğer cihazlar: her biri için ayrı kayıt açılır ve birbirine bağlanır
  const [also, setAlso] = useState<number[]>([]);
  const [busy, setBusy] = useState(false);
  const visit = idParam('ziyaret');
  const [chosen, setType] = useState<number | null>(null);
  const [urgent, setUrgent] = useState(false);
  const [complaint, setComplaint] = useState(maintenance ? 'Periyodik bakım' : '');
  const [tech, setTech] = useState(!may(me, 'servis.hepsi') ? String(me.id) : '');
  const where = usePlace(params.get('yer') === 'atolye' ? 'CARRY_IN' : 'ON_SITE');
  const typeId = chosen ?? (types.active.find((d) => d.behavior === (maintenance ? 'MAINTENANCE' : 'REPAIR')) ?? types.active[0])?.id;
  const owned = (devices.data ?? []).filter((d) => !customerId || d.customerId === customerId);
  const body = (device: number | null, withTicketId: number | null) => ({ customerId, deviceId: device, typeId, priority: urgent ? 'URGENT' : 'NORMAL', complaint, technicianId: tech ? Number(tech) : null, workshop: where.body(!!device), withTicketId });
  const save = () => send.mutate({ path: '/tickets', body: body(deviceId, visit) }, { onSuccess: async (t) => {
    setBusy(true);
    try { for (const d of also) await api('/tickets', 'POST', body(d, t.id)); } catch (e) { toast(`Diğer cihazların kaydı açılamadı: ${(e as Error).message}`, true); }
    navigate(`/servis/${t.id}`, { replace: true });
  } });
  return (
    <Page title="Yeni servis kaydı" back="/servis" narrow>
      <div className="card form">
        <div className="cell field"><span className="label">Ne için?</span><div className="chips">{types.active.map((d) => <button key={d.id} type="button" aria-pressed={typeId === d.id} className={typeId === d.id ? 'chip on' : 'chip'} onClick={() => setType(d.id)}>{d.name}</button>)}</div></div>
        <div className="cell"><Picker label="Müşteri" required options={customers.data ?? []} value={customerId} onChange={(v) => { setCustomer(v); if (devices.data?.find((d) => d.id === deviceId)?.customerId !== v) setDevice(null); }} /></div>
        {/* Seri numarasından aramak müşteriyi de seçer */}
        {(owned.length > 0 || deviceId) && <div className="cell"><Picker label={customerId ? 'Cihaz' : 'ya da cihaz / seri no'} options={owned} value={deviceId} onChange={(v) => { setDevice(v); const d = devices.data?.find((x) => x.id === v); if (d) setCustomer(d.customerId); }} /></div>}
        {deviceId && owned.length > 1 && <div className="cell field"><span className="label">Aynı ziyarette başka cihaza da bakılacak mı?</span><div className="chips">{owned.filter((d) => d.id !== deviceId).map((d) => <button key={d.id} type="button" aria-pressed={also.includes(d.id)} className={also.includes(d.id) ? 'chip on' : 'chip'} onClick={() => setAlso(also.includes(d.id) ? also.filter((x) => x !== d.id) : [...also, d.id])}>{d.label}</button>)}</div>
          <small>{also.length ? `${also.length + 1} cihaz için ayrı kayıt açılır ve birbirine bağlanır; garanti, sözleşme ve sayaç her cihazda ayrı tutulur.` : 'Seçerseniz her cihaz için ayrı kayıt açılır ve aynı ziyarete bağlanır.'}</small></div>}
        {where.ui(!!deviceId)}
        <div className="cell field"><label htmlFor="complaint">Arıza veya yapılacak iş *</label><textarea id="complaint" rows={4} value={complaint} onChange={(e) => setComplaint(e.target.value)} /></div>
        {may(me, 'servis.hepsi') && <div className="cell field"><label htmlFor="tech">Teknisyen</label><Dropdown id="tech" label="Teknisyen" value={tech} onChange={(v) => setTech(String(v))} options={[{ id: '', label: 'Sonra atanacak' }, ...(techs.data ?? []).map((t) => ({ id: String(t.id), label: t.label }))]} /></div>}
        <label className="check cell"><input type="checkbox" checked={urgent} onChange={(e) => setUrgent(e.target.checked)} /><span>Acil</span></label>
      </div>
      <div className="dock"><button className="btn primary" disabled={!customerId || !typeId || !complaint.trim() || !where.ok(!!deviceId) || send.isPending || busy} onClick={save}>{send.isPending || busy ? 'Açılıyor…' : also.length ? `${also.length + 1} kaydı aç` : 'Kaydı aç'}</button></div>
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
  // office: ücretlendirir ve faturalar. wide: bütün kayıtları görür, başkasına atar
  const office = may(me, 'servis.ucret');
  const wide = may(me, 'servis.hepsi');
  const [stok, satis] = [me.modules.includes('stok'), me.modules.includes('satis')];
  const closed = !isOpen(t);
  const navigate = useNavigate();
  const types = useDefs('TICKET_TYPE');
  const states = useTicketStates();
  const siblings = useGet<TicketRow[]>(`/tickets/${t.id}/siblings`);
  const meter = useGet<{ readOn: string | null; bw: number; color: number; createdBy: string; ours: boolean; origin: 'SOLD' | 'OTHER' | null } | null>(`/tickets/${t.id}/meter`, !!t.deviceId);
  const [sub, open] = useSub();
  const send = useSend<{ invoiceId: number }>('Kaydedildi');
  const products = useGet<ProductOption[]>('/lookup/products', sub === 'parca');
  const settings = useGet<Settings>('/settings', isOffice(me));
  const techs = useGet<Option[]>('/lookup/technicians', wide);
  const run = (path: string, method: string, body: unknown = {}, close = false) => send.mutate({ path: base + path, method, body }, { onSuccess: () => close && open(null) });
  const setStatus = (status: string, resolution?: string, close = false) => run('/status', 'PUT', { status, resolution }, close);
  const form = { busy: send.isPending, onClose: () => open(null), sub: `${t.no}, ${t.customerTitle}` };

  const atelier = workshopPage(sub, d, me, run, form);
  if (atelier) return atelier;
  if (sub === 'plan') return <PlanForm id={t.id} onClose={() => open(null)} />;
  if (sub === 'sure') return <FormPage {...form} title="Süre ekle" initial={{ date: today(), minutes: 30 }} onSubmit={(v) => run('/work', 'POST', v, true)}
    fields={[{ name: 'minutes', label: 'Süre (dakika)', type: 'int', required: true, quick: ['15', '30', '45', '60', '90', '120'].map((v) => ({ value: v, label: duration(Number(v)) })) }, { name: 'date', label: 'Tarih', type: 'date', required: true }, { name: 'note', label: 'Not' }]} />;
  if (sub === 'parca') return <FormPage {...form} title="Parça ekle" initial={{ qty: 1 }} submit="Ekle" onSubmit={(v) => run('/parts', 'POST', v, true)}
    fields={[{ name: 'productId', label: 'Parça', type: 'pick', required: true, pick: (products.data ?? []).map((p) => ({ id: p.id, label: p.label, hint: `${num(p.stockQty)} ${p.unit}` })) }, { name: 'qty', label: 'Miktar', type: 'number', required: true, hint: 'Eklenen parça hemen stoktan düşer.' },
      ...(office ? [{ name: 'unitPrice', label: 'Birim fiyat (KDV hariç)', type: 'number' as const, hint: 'Boş bırakılırsa ürünün satış fiyatı kullanılır.' }] : [])]} />;
  if (sub === 'sayac') return <FormPage {...form} title="Sayaç oku" initial={{ color: 0 }} onSubmit={(v) => run('/meter', 'POST', { bw: v.bw, color: v.color ?? 0 }, true)}
    fields={[{ name: 'bw', label: 'Siyah/beyaz sayaç', type: 'int', required: true }, ...(d.deviceColor ? [{ name: 'color', label: 'Renkli sayaç', type: 'int' as const, required: true }] : [])]} />;
  if (sub?.startsWith('tamamla') && !closed) return <FormPage {...form} title="Kaydı tamamla" initial={{ resolution: d.resolution }} submit="Tamamla" onSubmit={(v) => (sub.includes(':') ? run('/state', 'PUT', { stateId: Number(sub.split(':')[1]), resolution: v.resolution }, true) : setStatus('COMPLETED', v.resolution, true))} fields={[{ name: 'resolution', label: 'Ne yapıldı?', type: 'area', required: true }]} />;
  if (sub === 'ucret') return <FormPage {...form} title="Ücretlendirme" initial={{ ...d, laborFee: t.laborFee, mode: t.laborFee != null || !d.work.length ? 'fee' : 'rate' }}
    onSubmit={(v) => run('/billing', 'PUT', { laborCovered: !!v.laborCovered, partsCovered: !!v.partsCovered, laborRate: v.laborRate ?? d.laborRate, laborFee: v.mode === 'fee' && !v.laborCovered ? v.laborFee ?? 0 : null }, true)}
    fields={[{ name: 'laborCovered', label: 'İşçilik ücretsiz', type: 'check', hint: 'Garanti veya sözleşme kapsamında' },
      { name: 'mode', label: 'İşçilik nasıl ücretlensin?', type: 'select', show: (v) => !v.laborCovered, options: [{ value: 'fee', label: 'Toplam işçilik ücretini yazacağım' }, { value: 'rate', label: 'Saat ücreti × çalışılan süre' }] },
      { name: 'laborFee', label: 'İşçilik ücreti (₺, KDV hariç)', type: 'number', required: true, show: (v) => !v.laborCovered && v.mode === 'fee', hint: d.totalMinutes ? `Girilen süre ${duration(d.totalMinutes)}; saatlik karşılığı kendiliğinden hesaplanır.` : 'Süre girerseniz saatlik karşılığı kendiliğinden hesaplanır.' },
      { name: 'laborRate', label: 'Saat ücreti (₺, KDV hariç)', type: 'number', required: true, show: (v) => !v.laborCovered && v.mode === 'rate', hint: d.totalMinutes ? `Girilen süre ${duration(d.totalMinutes)}.` : 'Tutar, girilen süreyle çarpılarak bulunur.' },
      { name: 'partsCovered', label: 'Parçalar ücretsiz', type: 'check', hint: 'Garanti veya sözleşme kapsamında' }]} />;

  const cancelled = t.status === 'CANCELLED';
  // Cihaz atölyeye girdiyse (ya da girecekse) akışta atölye ve teslim adımları da vardır
  const workshopJob = t.place !== 'ON_SITE' || t.custody !== 'CUSTOMER';
  const canInvoice = satis && office && t.status === 'COMPLETED' && !t.invoiced && !t.closedUnbilled && d.billableNet > 0;
  // Tamamlanmış, faturası olmayan kayıt ya faturalanır ya da faturasız kapatılır (KDV'siz tutar borç yazılır)
  const billing = office && t.status === 'COMPLETED' && !t.invoiced && !t.closedUnbilled;
  const invoice = () => send.mutate({ path: `${base}/invoice` }, { onSuccess: (r) => navigate(`/faturalar/${r.invoiceId}`) });
  // Aynı ziyaretin tamamlanmış kayıtları tek faturada toplanır; her cihazın kaydı yine ayrıdır
  const invoiceVisit = () => send.mutate({ path: `${base}/invoice-visit` }, { onSuccess: (r) => navigate(`/faturalar/${r.invoiceId}`) });
  const next = states.next(t).filter((x) => x.category !== 'CANCELLED');
  const quote = { NONE: 'Verilmedi', WAITING: 'cevap bekleniyor', APPROVED: 'onaylandı', REJECTED: 'kabul edilmedi' }[t.quoteStatus];
  const device = t.deviceLabel ?? t.itemName;

  return (
    <Page title={t.customerTitle} sub={<>{t.no}, {types.name(t.typeId)}</>} back="/servis" action={<>
      {t.priority === 'URGENT' && <span className="badge red">Acil</span>}<span className={`badge ${t.coverage === 'NONE' ? 'gray' : 'green'}`}>{T[t.coverage]}</span>{cancelled && <StateBadge t={t} />}
      {t.custody === 'CUSTOMER' && <Link className="btn small" to={`/servis/${t.id}/fis`}>Servis formu</Link>}
      {/* Durum, Jira'daki gibi başlıktaki kutudan seçilir; kutuda yalnızca Ayarlar'da tanımlı geçişler çıkar */}
      {!cancelled && <PickButton title="Durum" className={`btn small status ${states.tone(t)}`} disabled={send.isPending || !next.length} value={[t.stateId ?? '']} options={[{ id: t.stateId ?? '', label: states.name(t) }, ...next.map((x) => ({ id: x.id, label: x.name, tone: CATEGORY[x.category][1] }))]}
        onPick={(v) => { const to = next.find((x) => x.id === v); if (to) to.category === 'COMPLETED' ? open(`tamamla:${to.id}`) : run('/state', 'PUT', { stateId: to.id }); }}>{states.name(t)}<svg viewBox="0 0 20 20" width="16" height="16" aria-hidden="true"><path d="M5 7.5l5 5 5-5" fill="none" stroke="currentColor" strokeWidth="1.8" strokeLinecap="round" strokeLinejoin="round" /></svg></PickButton>}
      {/* Fatura, kayıt tamamlanınca kesilir; teslimden önce de sonra da olur. Tutar yoksa düğme neden basılamadığını söyler. */}
      {billing && <ConfirmButton className="btn small" label="Cari servis olarak kapat" confirm="Cari servis olarak kapat" disabled={send.isPending}
        question={d.billableNet > 0 ? `Fatura kesilmeyecek. Müşteriye ${money(d.billableNet)} borç yazılacak (cari satışta ve cari serviste KDV eklenmez). Sonradan geri alabilirsiniz.` : 'Yansıyacak tutar yok; borç yazılmaz, kayıt yalnızca fatura bekleyenlerden çıkar.'} onConfirm={() => run('/close-unbilled', 'POST')} />}
      {satis && billing && <button className="btn small primary" disabled={!canInvoice || send.isPending} title={canInvoice ? undefined : 'Faturalanacak tutar yok'} onClick={invoice}>Fatura oluştur</button>}
      {may(me, 'musteri.tahsilat') && t.closedUnbilled && (d.unbilledAmount ?? 0) > 0 && <Link className="btn small primary" to={`/musteriler/${t.customerId}?s=tahsilat&belge=TICKET:${t.id}&tutar=${d.unbilledAmount}`}>Tahsilat gir</Link>}
      {satis && office && d.invoiceId && <Link className="btn small" to={`/faturalar/${d.invoiceId}`}>Faturayı aç</Link>}
    </>}>
      {t.status === 'COMPLETED' && !t.invoiced && !t.closedUnbilled && !office && <p className="who-note">Kayıt tamamlandı. Ücretlendirmeyi ve faturayı yetkili kullanıcı yapar.</p>}
      <div className="grid main">
        <div className="stack">
          <Card>
            <div className="sum">
              <div className="sum-wide"><small>Yapılacak iş</small><p>{t.complaint}</p>{d.resolution && <p><b>Yapılan işlem: </b>{d.resolution}</p>}</div>
              <div><small>Müşteri</small>{me.access.musteri !== 'NONE' ? <Link className="link-text" to={`/musteriler/${t.customerId}`}>{t.customerTitle}</Link> : <b>{t.customerTitle}</b>}{d.siteName && <span className="muted">Şube: {d.siteName}</span>}{d.customerAddress && <span className="muted">{d.customerAddress}</span>}
                {(d.customerPhone || d.customerAddress) && <span className="inline">
                  {d.customerPhone && <a className="btn small" href={`tel:${d.customerPhone.replace(/[^\d+]/g, '')}`}>Ara</a>}
                  {d.customerAddress && <a className="btn small" target="_blank" rel="noreferrer" href={`https://www.google.com/maps/search/?api=1&query=${encodeURIComponent(d.customerAddress)}`}>Yol tarifi</a>}
                </span>}</div>
              <div><small>Cihaz</small>{!device ? <b>Kayıtlı değil</b> : wide && t.deviceId ? <Link className="link-text" to={`/cihazlar/${t.deviceId}`}>{device}</Link> : <b>{device}</b>}{d.deviceLocation && <span className="muted">{d.deviceLocation}</span>}
                {meter.data?.ours ? <span className="badge blue">Bizim, kirada</span> : meter.data?.origin && <span className="badge gray">{meter.data.origin === 'SOLD' ? 'Bizden satın aldı' : 'Başka yerden almış'}</span>}
                {meter.data?.readOn && <span className="muted">Son sayaç: S/B {num(meter.data.bw)}{d.deviceColor ? `, renkli ${num(meter.data.color)}` : ''} ({day(meter.data.readOn!)})</span>}
                {!closed && <span className="inline">{t.deviceId && <button className="btn small" onClick={() => open('sayac')}>Sayaç oku</button>}{!workshopJob && <button className="btn small" onClick={() => open(device ? 'teslimal' : 'atolye')}>Atölyeye al</button>}{!siblings.data?.length && <Link className="btn small" to={`/servis/yeni?musteri=${t.customerId}&ziyaret=${t.id}`}>Başka cihaz ekle</Link>}</span>}</div>
              <div><small>Teknisyen</small><b>{t.technicianName ?? 'Henüz atanmadı'}</b>{!closed && (wide ? <PickButton title="Teknisyen" className="btn small" options={[{ id: '', label: 'Atanmamış' }, ...(techs.data ?? [])]} value={[t.technicianId ?? '']} onPick={(v) => run('/technician', 'PUT', { technicianId: v || null })}>{t.technicianId ? 'Değiştir' : 'Ata'}</PickButton> : !t.technicianId && <button className="btn small" onClick={() => run('/technician', 'PUT', { technicianId: me.id })}>Üstüme al</button>)}</div>
              <div><small>Müşteriye yansıyacak</small><b>{money(d.billableNet)}</b><span className="muted">İşçilik {d.laborCovered ? 'ücretsiz' : t.laborFee != null ? `${money(t.laborFee)}${d.totalMinutes ? ` (${duration(d.totalMinutes)}, saati ${money(t.laborFee / (d.totalMinutes / 60))})` : ''}` : `${money(d.laborRate)}/saat${d.totalMinutes ? ` × ${duration(d.totalMinutes)}` : ''}`}, parça {d.partsCovered ? 'ücretsiz' : 'ücretli'}. KDV hariç.</span>
                {t.closedUnbilled && <span className="muted">Cari servis olarak kapatıldı{(d.unbilledAmount ?? 0) > 0 ? `, müşteriye ${money(d.unbilledAmount!)} borç yazıldı` : ', borç yazılmadı'}.</span>}
                {satis && billing && !canInvoice && <span className="neg">Faturalanacak tutar yok: süre ya da parça girilmemiş, ya da iş garanti veya sözleşme kapsamında ücretsiz.</span>}
                {t.invoiced && <span className="muted">Faturalandı</span>}
                {office && !t.invoiced && !t.closedUnbilled && !cancelled && <button className="btn small" onClick={() => open('ucret')}>Düzenle</button>}</div>
              <div><small>Teklif</small><b>{d.quoteAmount != null ? money(d.quoteAmount) : quote}</b>{d.quoteAmount != null && <span className="muted">{quote}</span>}
                {office && !closed && <button className="btn small" onClick={() => open('teklif')}>{t.quoteStatus === 'NONE' ? 'Teklif ver' : 'Güncelle'}</button>}</div>
            </div>
            <PlanLine id={t.id} closed={closed} onPlan={() => open('plan')} />
          </Card>
          {(siblings.data?.length ?? 0) > 0 && <Card title="Aynı ziyaretteki diğer cihazlar" sub="Her cihazın kendi kaydı vardır" action={!closed && <Link className="btn small" to={`/servis/yeni?musteri=${t.customerId}&ziyaret=${t.id}`}>Cihaz ekle</Link>}>
            {siblings.data!.map((x) => <Row key={x.id} to={`/servis/${x.id}`} title={x.deviceLabel ?? x.itemName ?? 'Cihaz yazılmamış'} sub={`${x.no}, ${x.complaint}`} right={<StateBadge t={x} />} />)}
            {satis && billing && siblings.data!.some((x) => x.status === 'COMPLETED' && !x.invoiced && !x.closedUnbilled) && <div className="actions"><ConfirmButton className="btn" label="Ziyareti tek faturada topla" confirm="Tek fatura oluştur" disabled={send.isPending}
              question="Bu kayıt ve aynı ziyaretteki tamamlanmış diğer kayıtlar tek bir fatura taslağında toplanacak. Henüz tamamlanmamış kayıtlar dışarıda kalır." onConfirm={invoiceVisit} /></div>}
          </Card>}
          <Card title={stok ? 'Çalışma ve parçalar' : 'Çalışma'} sub={d.work.length ? `Toplam ${duration(d.totalMinutes)}` : undefined} action={!closed && <><button className="btn small" onClick={() => open('sure')}>Süre ekle</button>{stok && <button className="btn small" onClick={() => open('parca')}>Parça ekle</button>}</>}>
            {d.work.map((w) => <Row key={w.id} title={duration(w.minutes)} sub={[w.userName, day(w.date), w.note].filter(Boolean).join(', ')}
              right={!closed && (wide || w.userId === me.id) && <ConfirmButton className="btn small quiet" label="Sil" question={`${duration(w.minutes)} çalışma silinsin mi?`} confirm="Sil" onConfirm={() => run(`/work/${w.id}`, 'DELETE')} />} />)}
            {stok && d.parts.map((p) => <Row key={p.id} title={p.name} sub={`${num(p.qty)} ${p.unit} × ${money(p.unitPrice)}`}
              right={<>{money(p.net)}{!closed && <ConfirmButton className="btn small quiet" label="Çıkar" question={`${p.name} kayıttan çıkarılıp stoğa geri eklensin mi?`} confirm="Çıkar" onConfirm={() => run(`/parts/${p.id}`, 'DELETE')} />}</>} />)}
            {!d.work.length && !(stok && d.parts.length) && <p className="muted">{stok ? 'Henüz süre ya da parça girilmedi.' : 'Henüz süre girilmedi.'}</p>}
          </Card>
          <WorkshopCard d={d} open={open} run={run} notice={settings.data?.uncollectedDays ?? 15} />
          <TicketKnowledge ticketId={t.id} faultGroupId={t.faultGroupId} closed={closed} hasResolution={!!d.resolution} />
          <DocUnitsCard kind="TICKET" refId={t.id} active />
          <ExtraCard entity="TICKET" id={t.id} />
          {office && t.closedUnbilled && <div className="actions"><ConfirmButton className="btn danger" label="Cari servis kapatmasını geri al" confirm="Geri al" question="Müşteriye yazılan borç ters kayıtla geri alınacak; kayıt yeniden faturalanabilir ya da cari servis olarak kapatılabilir." onConfirm={() => run('/reopen-billing', 'POST')} /></div>}
          {!closed && <div className="actions"><ConfirmButton className="btn danger" label="Kaydı iptal et" question="Servis kaydı iptal edilecek. İptal edilen kayıt yeniden açılamaz." confirm="İptal et" onConfirm={() => setStatus('CANCELLED')} /></div>}
        </div>
        <RecordSide entity="TICKET" id={t.id} />
      </div>
    </Page>
  );
}
