import { type DragEvent, useState } from 'react';
import { Link, useNavigate, useParams, useSearchParams } from 'react-router-dom';
import { type DeviceOption, type Me, type Option, type ProductOption, type TicketDetail, type TicketRow, type TicketStatus, useDefs, useGet, useSend } from '../api';
import { day, duration, fold, L, money, moment, num, T, today } from '../format';
import { Badge, Card, Chips, type Column, ConfirmButton, FormPage, Loaded, Page, Picker, Row, Search, Select, Table, usePeriod, useSub, useWide } from '../ui';

export const isOpen = (t: TicketRow) => t.status !== 'COMPLETED' && t.status !== 'CANCELLED';
export const TicketItem = ({ t }: { t: TicketRow }) => (
  <Row to={`/servis/${t.id}`} title={t.customerTitle} sub={<><span className="clamp">{t.complaint}</span>{[t.deviceLabel, t.technicianName ?? 'Atanmamış'].filter(Boolean).join(', ')}</>}
    right={<><Badge map="ticketStatus" value={t.status} />{t.priority === 'URGENT' && <span className="badge red">Acil</span>}</>} />
);
const date = (iso: string) => day(new Date(iso).toLocaleDateString('sv-SE'));

type Filter = 'ACTIVE' | 'MINE' | 'URGENT' | 'UNASSIGNED' | 'WAITING_PART' | 'TO_INVOICE' | 'ALL';
const FILTERS: [Filter, string, (t: TicketRow, me: Me) => boolean][] = [
  ['ACTIVE', 'Açık', isOpen], ['MINE', 'Benim', (t, me) => isOpen(t) && t.technicianId === me.id], ['URGENT', 'Acil', (t) => isOpen(t) && t.priority === 'URGENT'],
  ['UNASSIGNED', 'Atanmamış', (t) => isOpen(t) && !t.technicianId], ['WAITING_PART', 'Parça bekliyor', (t) => t.status === 'WAITING_PART'],
  ['TO_INVOICE', 'Fatura bekliyor', (t) => t.toInvoice], ['ALL', 'Tümü', () => true],
];

export function Tickets({ me }: { me: Me }) {
  const [params, setParams] = useSearchParams();
  const [q, setQ] = useState('');
  const [tech, setTech] = useState('');
  const [type, setType] = useState('');
  const [period, inPeriod] = usePeriod();
  const isWide = useWide();
  const list = useGet<TicketRow[]>('/tickets');
  const types = useDefs('TICKET_TYPE');
  const board = isWide && params.get('g') === 'pano';
  const filters = FILTERS.filter(([k]) => (k !== 'TO_INVOICE' || (me.role !== 'TECHNICIAN' && me.modules.includes('satis'))));
  const current = (params.get('f') ?? 'ACTIVE') as Filter;
  const set = (k: string, v: string) => setParams((p) => { p.set(k, v); return p; }, { replace: true });
  const key = fold(q);
  const base = (list.data ?? []).filter((t) => (!tech || String(t.technicianId ?? 0) === tech) && (!type || String(t.typeId) === type) && inPeriod(new Date(t.openedAt).toLocaleDateString('sv-SE'))
    && fold(`${t.no} ${t.customerTitle} ${t.deviceLabel ?? ''} ${t.complaint} ${t.technicianName ?? ''}`).includes(key));
  const rows = base.filter((t) => (filters.find(([k]) => k === current) ?? filters[0])[2](t, me));
  const techs = [...new Map((list.data ?? []).filter((t) => t.technicianId).map((t) => [t.technicianId, t.technicianName])).entries()];
  return (
    <Page title="Servis kayıtları" action={<>{isWide && <Chips value={board ? 'pano' : 'liste'} onChange={(v) => set('g', v)} options={[['liste', 'Liste'], ['pano', 'Pano']]} />}<Link className="btn primary small" to="/servis/yeni">Yeni kayıt</Link></>}>
      <div className="toolbar">
        <Search value={q} onChange={setQ} placeholder="Müşteri, cihaz, seri no, arıza ara" />
        {me.role !== 'TECHNICIAN' && <Select label="Teknisyen" value={tech} onChange={setTech} options={[{ value: '', label: 'Tüm teknisyenler' }, ...techs.map(([id, n]) => ({ value: String(id), label: n! })), { value: '0', label: 'Atanmamış' }]} />}
        <Select label="Tür" value={type} onChange={setType} options={[{ value: '', label: 'Tüm türler' }, ...types.all.map((d) => ({ value: String(d.id), label: d.name }))]} />
        {period}
      </div>
      {!board && <Chips value={current} onChange={(v) => set('f', v)} options={filters.map(([k, l, f]) => [k, l, k === 'ALL' ? undefined : base.filter((t) => f(t, me)).length])} />}
      <Loaded q={list}>{() => (board ? <Board rows={base} /> : <TicketTable rows={rows} csv="servis-kayitlari" />)}</Loaded>
    </Page>
  );
}

export function TicketTable({ rows, csv, hideCustomer }: { rows: TicketRow[]; csv?: string; hideCustomer?: boolean }) {
  const types = useDefs('TICKET_TYPE');
  const columns: Column<TicketRow>[] = [
    { head: 'No', cell: (t) => t.no, text: (t) => t.no, sort: (t) => t.no },
    ...(hideCustomer ? [] : [{ head: 'Müşteri', cell: (t: TicketRow) => t.customerTitle, text: (t: TicketRow) => t.customerTitle, sort: (t: TicketRow) => t.customerTitle }]),
    { head: 'Arıza / iş', cell: (t) => <>{t.complaint.length > 70 ? `${t.complaint.slice(0, 70)}…` : t.complaint}<small>{t.deviceLabel}</small></>, text: (t) => `${t.complaint} (${t.deviceLabel ?? 'cihazsız'})` },
    { head: 'Tür', cell: (t) => types.name(t.typeId), text: (t) => types.name(t.typeId), sort: (t) => types.name(t.typeId) },
    { head: 'Teknisyen', cell: (t) => t.technicianName ?? <span className="neg">Atanmamış</span>, text: (t) => t.technicianName ?? '', sort: (t) => t.technicianName ?? '' },
    { head: 'Açılış', cell: (t) => date(t.openedAt), text: (t) => date(t.openedAt), sort: (t) => t.openedAt },
    { head: 'Durum', cell: (t) => <><Badge map="ticketStatus" value={t.status} /> {t.priority === 'URGENT' && <span className="badge red">Acil</span>}</>, text: (t) => L.ticketStatus[t.status][0], sort: (t) => t.status },
  ];
  return <Table rows={rows} columns={columns} rowKey={(t) => t.id} to={(t) => `/servis/${t.id}`} csv={csv} empty="Bu listede servis kaydı yok."
    phone={(t) => ({ title: hideCustomer ? t.no : t.customerTitle, sub: <><span className="clamp">{t.complaint}</span>{[t.deviceLabel, t.technicianName ?? 'Atanmamış'].filter(Boolean).join(', ')}</>, right: <><Badge map="ticketStatus" value={t.status} />{t.priority === 'URGENT' && <span className="badge red">Acil</span>}</> })} />;
}

/** Kartı sürükleyip durum değiştirme. Tamamlama, yapılan iş yazılacağı için kaydın içinden yapılır. */
function Board({ rows }: { rows: TicketRow[] }) {
  const send = useSend('Durum değişti');
  const navigate = useNavigate();
  const [over, setOver] = useState<string | null>(null);
  const lanes: TicketStatus[] = ['OPEN', 'IN_PROGRESS', 'WAITING_PART', 'COMPLETED'];
  const drop = (e: DragEvent, status: TicketStatus) => {
    e.preventDefault();
    setOver(null);
    const t = rows.find((x) => x.id === Number(e.dataTransfer.getData('text/plain')));
    if (!t || t.status === status) return;
    if (status === 'COMPLETED') navigate(`/servis/${t.id}?s=tamamla`);
    else send.mutate({ path: `/tickets/${t.id}/status`, method: 'PUT', body: { status } });
  };
  return (
    <div className="board">
      {lanes.map((s) => {
        const items = rows.filter((t) => t.status === s);
        return (
          <section key={s} className={over === s ? 'lane over' : 'lane'} onDragOver={(e) => { e.preventDefault(); setOver(s); }} onDragLeave={() => setOver(null)} onDrop={(e) => drop(e, s)}>
            <h2>{L.ticketStatus[s][0]}<span>{items.length}</span></h2>
            {items.slice(0, 40).map((t) => (
              <Link key={t.id} to={`/servis/${t.id}`} className="ticket" draggable onDragStart={(e) => e.dataTransfer.setData('text/plain', String(t.id))}>
                <b>{t.customerTitle}</b><span className="clamp">{t.complaint}</span><small>{t.technicianName ?? 'Atanmamış'}, {date(t.openedAt)}</small>{t.priority === 'URGENT' && <span><span className="badge red">Acil</span></span>}
              </Link>
            ))}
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
  const typeId = chosen ?? (types.active.find((d) => d.behavior === (maintenance ? 'MAINTENANCE' : 'REPAIR')) ?? types.active[0])?.id;
  const owned = (devices.data ?? []).filter((d) => !customerId || d.customerId === customerId);
  const save = () => send.mutate({ path: '/tickets', body: { customerId, deviceId, typeId, priority: urgent ? 'URGENT' : 'NORMAL', complaint, technicianId: tech ? Number(tech) : null } },
    { onSuccess: (t) => navigate(`/servis/${t.id}`, { replace: true }) });
  return (
    <Page title="Yeni servis kaydı" back="/servis" narrow>
      <div className="card form">
        <div className="cell field"><span className="label">Ne için?</span><div className="chips">{types.active.map((d) => <button key={d.id} type="button" aria-pressed={typeId === d.id} className={typeId === d.id ? 'chip on' : 'chip'} onClick={() => setType(d.id)}>{d.name}</button>)}</div></div>
        <div className="cell"><Picker label="Müşteri" required options={customers.data ?? []} value={customerId} onChange={(v) => { setCustomer(v); if (devices.data?.find((d) => d.id === deviceId)?.customerId !== v) setDevice(null); }} /></div>
        {/* Seri numarasından aramak müşteriyi de seçer */}
        {(owned.length > 0 || deviceId) && <div className="cell"><Picker label={customerId ? 'Cihaz' : 'ya da cihaz / seri no'} options={owned} value={deviceId} onChange={(v) => { setDevice(v); const d = devices.data?.find((x) => x.id === v); if (d) setCustomer(d.customerId); }} /></div>}
        <div className="cell field"><label htmlFor="complaint">Arıza veya yapılacak iş *</label><textarea id="complaint" rows={4} value={complaint} onChange={(e) => setComplaint(e.target.value)} /></div>
        {me.role !== 'TECHNICIAN' && <div className="cell field"><label htmlFor="tech">Teknisyen</label><select id="tech" value={tech} onChange={(e) => setTech(e.target.value)}><option value="">Sonra atanacak</option>{techs.data?.map((t) => <option key={t.id} value={t.id}>{t.label}</option>)}</select></div>}
        <label className="check cell"><input type="checkbox" checked={urgent} onChange={(e) => setUrgent(e.target.checked)} /><span>Acil</span></label>
      </div>
      <div className="dock"><button className="btn primary" disabled={!customerId || !typeId || !complaint.trim() || send.isPending} onClick={save}>{send.isPending ? 'Açılıyor…' : 'Kaydı aç'}</button></div>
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
  const techs = useGet<Option[]>('/lookup/technicians', sub === 'teknisyen');
  const run = (path: string, method: string, body: unknown = {}, close = false) => send.mutate({ path: base + path, method, body }, { onSuccess: () => close && open(null) });
  const setStatus = (status: string, resolution?: string, close = false) => run('/status', 'PUT', { status, resolution }, close);
  const form = { busy: send.isPending, onClose: () => open(null), sub: `${t.no}, ${t.customerTitle}` };

  if (sub === 'sure') return <FormPage {...form} title="Süre ekle" initial={{ date: today(), minutes: 30 }} onSubmit={(v) => run('/work', 'POST', v, true)}
    fields={[{ name: 'minutes', label: 'Süre (dakika)', type: 'int', required: true, quick: ['15', '30', '45', '60', '90', '120'].map((v) => ({ value: v, label: duration(Number(v)) })) }, { name: 'date', label: 'Tarih', type: 'date', required: true }, { name: 'note', label: 'Not' }]} />;
  if (sub === 'parca') return <FormPage {...form} title="Parça ekle" initial={{ qty: 1 }} submit="Ekle" onSubmit={(v) => run('/parts', 'POST', v, true)}
    fields={[{ name: 'productId', label: 'Parça', type: 'pick', required: true, pick: (products.data ?? []).map((p) => ({ id: p.id, label: p.label, hint: `${num(p.stockQty)} ${p.unit}` })) }, { name: 'qty', label: 'Miktar', type: 'number', required: true, hint: 'Eklenen parça hemen stoktan düşer.' },
      ...(office ? [{ name: 'unitPrice', label: 'Birim fiyat (KDV hariç)', type: 'number' as const, hint: 'Boş bırakılırsa ürünün satış fiyatı kullanılır.' }] : [])]} />;
  if (sub === 'sayac') return <FormPage {...form} title="Sayaç oku" initial={{ color: 0 }} onSubmit={(v) => run('/meter', 'POST', { bw: v.bw, color: v.color ?? 0 }, true)}
    fields={[{ name: 'bw', label: 'Siyah/beyaz sayaç', type: 'int', required: true }, ...(d.deviceColor ? [{ name: 'color', label: 'Renkli sayaç', type: 'int' as const, required: true }] : [])]} />;
  if (sub === 'tamamla' && !closed) return <FormPage {...form} title="Kaydı tamamla" initial={{ resolution: d.resolution }} submit="Tamamla" onSubmit={(v) => setStatus('COMPLETED', v.resolution, true)} fields={[{ name: 'resolution', label: 'Ne yapıldı?', type: 'area', required: true }]} />;
  if (sub === 'teknisyen') return <FormPage {...form} title="Teknisyen ata" initial={{ technicianId: t.technicianId }} onSubmit={(v) => run('/technician', 'PUT', v, true)} fields={[{ name: 'technicianId', label: 'Teknisyen', type: 'pick', pick: techs.data ?? [] }]} />;
  if (sub === 'ucret') return <FormPage {...form} title="Ücretlendirme" initial={d} onSubmit={(v) => run('/billing', 'PUT', v, true)}
    fields={[{ name: 'laborCovered', label: 'İşçilik ücretsiz', type: 'check', hint: 'Garanti veya sözleşme kapsamında' }, { name: 'partsCovered', label: 'Parçalar ücretsiz', type: 'check', hint: 'Garanti veya sözleşme kapsamında' }, { name: 'laborRate', label: 'Saat ücreti (KDV hariç)', type: 'number', required: true }]} />;

  return (
    <Page title={t.customerTitle} sub={<>{t.no}, {types.name(t.typeId)}</>} back="/servis" action={<>{t.priority === 'URGENT' && <span className="badge red">Acil</span>}<span className={`badge ${t.coverage === 'NONE' ? 'gray' : 'green'}`}>{T[t.coverage]}</span><Badge map="ticketStatus" value={t.status} /></>}>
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
          {stok && <Card title="Parçalar">
            {d.parts.length ? d.parts.map((p) => <Row key={p.id} title={p.name} sub={`${num(p.qty)} ${p.unit} × ${money(p.unitPrice)}`}
              right={<>{money(p.net)}{!closed && <ConfirmButton className="btn small quiet" label="Çıkar" question={`${p.name} kayıttan çıkarılıp stoğa geri eklensin mi?`} confirm="Çıkar" onConfirm={() => run(`/parts/${p.id}`, 'DELETE')} />}</>} />) : <p className="muted">Parça kullanılmadı.</p>}
          </Card>}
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
            <Row title="Teknisyen" sub={t.technicianName ?? 'Henüz atanmadı'} right={!closed && (office ? <button className="btn small" onClick={() => open('teknisyen')}>Değiştir</button> : !t.technicianId && <button className="btn small" onClick={() => run('/technician', 'PUT', { technicianId: me.id })}>Üstüme al</button>)} />
            <Row title="Müşteriye yansıyacak" sub={`İşçilik ${d.laborCovered ? 'ücretsiz' : `${money(d.laborRate)}/saat`}, parça ${d.partsCovered ? 'ücretsiz' : 'ücretli'}. KDV hariç.`} right={<>{money(d.billableNet)}{office && !t.invoiced && t.status !== 'CANCELLED' && <button className="btn small" onClick={() => open('ucret')}>Düzenle</button>}</>} />
          </Card>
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
