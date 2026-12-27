import { useState } from 'react';
import { Link } from 'react-router-dom';
import { useGet, useSend } from '../api';
import { useDrag } from '../drag';
import { day } from '../format';
import { Card, FormPage, Loaded, Page, Row, useSub, useWide } from '../ui';

interface Job { id: number; no: string; customer: string; complaint: string | null; place: string; priority: string; status: string; state: string | null; technicianId: number | null; plannedOn: string | null; plannedAt: string | null; area: string | null; device: string | null }
interface Board { technicians: { id: number; name: string }[]; planned: Job[]; unplanned: Job[]; all: boolean }

const iso = (d: Date) => `${d.getFullYear()}-${String(d.getMonth() + 1).padStart(2, '0')}-${String(d.getDate()).padStart(2, '0')}`;
const add = (d: Date, n: number) => { const x = new Date(d); x.setDate(x.getDate() + n); return x; };
/** Haftanın pazartesisi. */
const monday = (d: Date) => add(d, -((d.getDay() + 6) % 7));
const DAY = new Intl.DateTimeFormat('tr-TR', { weekday: 'short', day: 'numeric', month: 'short' });
const time = (t: string | null) => (t ? t.slice(0, 5) : '');
const done = (j: Job) => j.status === 'COMPLETED';

/** Kaydı planlama formu: teknisyen, gün, saat. Takvimden ve servis kaydının sayfasından açılır. */
export function PlanForm({ id, onClose }: { id: number; onClose: () => void }) {
  const job = useGet<Job>(`/tickets/plan/${id}`);
  const from = iso(new Date());
  const board = useGet<Board>(`/tickets/plan?from=${from}&to=${from}`);
  const send = useSend('Plan kaydedildi');
  if (!job.data || !board.data) return <Page title="Planla" onBack={onClose} narrow><Loaded q={job}>{() => null}</Loaded></Page>;
  const j = job.data;
  return <FormPage title="Planla" sub={`${j.no}, ${j.customer}`} busy={send.isPending} onClose={onClose} initial={{ technicianId: String(j.technicianId ?? ''), plannedOn: j.plannedOn ?? from, plannedAt: time(j.plannedAt) }}
    fields={[{ name: 'technicianId', label: 'Teknisyen', type: 'select', options: [{ value: '', label: 'Atanmamış' }, ...board.data.technicians.map((t) => ({ value: String(t.id), label: t.name }))] },
      { name: 'plannedOn', label: 'Gün', type: 'date', half: true, hint: 'Boş bırakırsanız plan kalkar.' }, { name: 'plannedAt', label: 'Saat', type: 'time', half: true }]}
    onSubmit={(v) => send.mutate({ path: `/tickets/plan/${id}`, method: 'PUT', body: { technicianId: Number(v.technicianId) || null, plannedOn: v.plannedOn || null, plannedAt: v.plannedAt || null } }, { onSuccess: onClose })} />;
}

/** Servis kaydının sayfasındaki plan satırı. */
export function PlanLine({ id, closed, onPlan }: { id: number; closed: boolean; onPlan: () => void }) {
  const j = useGet<Job>(`/tickets/plan/${id}`).data;
  if (!j || (closed && !j.plannedOn)) return null;
  return <Row onClick={closed ? undefined : onPlan} title={j.plannedOn ? `Planlanan gün: ${day(j.plannedOn)}${j.plannedAt ? `, ${time(j.plannedAt)}` : ''}` : 'Günü planlanmadı'} sub={closed ? undefined : 'Günü, saati ve teknisyeni değiştir'} right={closed ? undefined : '›'} />;
}

const Card1 = ({ j, drag }: { j: Job; drag?: object }) => (
  <Link to={`/servis/${j.id}`} className={`plan-card${j.priority === 'URGENT' ? ' urgent' : ''}${done(j) ? ' done' : ''}`} {...drag}>
    <b>{time(j.plannedAt) && <i>{time(j.plannedAt)}</i>}{j.customer}</b>
    <span className="clamp">{[j.device, j.complaint].filter(Boolean).join(': ')}</span>
    <small>{[j.no, j.area, done(j) ? 'Tamamlandı' : j.state].filter(Boolean).join(', ')}</small>
  </Link>
);

/**
 * Saha planlama takvimi: haftanın günleri sütun, teknisyenler satırdır. Günü belli olmayan açık işler altta durur; kart bir güne ve teknisyene sürüklenir.
 * Telefonda sürükleme yoktur: gün seçilir, işler teknisyene göre listelenir, "Planla" formuyla gün ve teknisyen değişir.
 */
export function ServicePlan() {
  const [start, setStart] = useState(() => monday(new Date()));
  const days = Array.from({ length: 7 }, (_, i) => add(start, i));
  const q = useGet<Board>(`/tickets/plan?from=${iso(days[0])}&to=${iso(days[6])}`);
  const wide = useWide();
  const today = iso(new Date());
  const [picked, setPicked] = useState(today);
  const [sub, open] = useSub();
  const send = useSend();
  const b = q.data;
  const drag = useDrag<string>((id, lane) => {
    const j = [...(b?.planned ?? []), ...(b?.unplanned ?? [])].find((x) => x.id === id);
    if (!j) return;
    const [tech, on] = lane.split('|');
    const technicianId = lane === 'yok' ? j.technicianId : Number(tech) || null;
    const plannedOn = lane === 'yok' ? null : on;
    if (j.technicianId === technicianId && j.plannedOn === plannedOn) return;
    send.mutate({ path: `/tickets/plan/${id}`, method: 'PUT', body: { technicianId, plannedOn, plannedAt: plannedOn === j.plannedOn ? j.plannedAt : null } });
  });
  if (sub?.startsWith('plan:')) return <PlanForm id={Number(sub.slice(5))} onClose={() => open(null)} />;
  const week = `${DAY.format(days[0])} - ${DAY.format(days[6])}`;
  const nav = <><button className="btn small" data-view onClick={() => setStart(add(start, -7))}>‹ Önceki</button><button className="btn small" data-view onClick={() => { setStart(monday(new Date())); setPicked(today); }}>Bu hafta</button><button className="btn small" data-view onClick={() => setStart(add(start, 7))}>Sonraki ›</button></>;
  if (!b) return <Page title="Takvim" action={nav}><Loaded q={q}>{() => null}</Loaded></Page>;
  // Atanmamış işler için ayrı satır; yalnızca kendi kaydını gören teknisyende yalnız kendisi ve atanmamışlar görünür
  const rows: { id: number; name: string }[] = [...b.technicians, { id: 0, name: 'Atanmamış' }];
  const at = (tech: number, on: string) => b.planned.filter((j) => (j.technicianId ?? 0) === tech && j.plannedOn === on);
  if (!wide) {
    const shown = days.some((d) => iso(d) === picked) ? picked : iso(days[0]);
    return (
      <Page title="Takvim" sub={week} action={nav}>
        <div className="chips plan-days">{days.map((d) => <button key={iso(d)} className={iso(d) === shown ? 'chip on' : 'chip'} onClick={() => setPicked(iso(d))}>{DAY.format(d)}{b.planned.some((j) => j.plannedOn === iso(d)) && <i />}</button>)}</div>
        {rows.map((r) => { const jobs = at(r.id, shown); return jobs.length > 0 && <Card key={r.id} title={r.name} sub={`${jobs.length} iş`}>{jobs.map((j) => <Row key={j.id} to={`/servis/${j.id}`} faded={done(j)} title={`${time(j.plannedAt)} ${j.customer}`.trim()} sub={[j.no, j.device, j.area].filter(Boolean).join(', ')}
          right={!done(j) && <button className="btn small quiet" onClick={(e) => { e.preventDefault(); open(`plan:${j.id}`); }}>Planla</button>} />)}</Card>; })}
        {!b.planned.some((j) => j.plannedOn === shown) && <p className="muted">Bu gün için planlanmış iş yok.</p>}
        <Card title="Günü belli olmayan işler" sub={b.unplanned.length ? `${b.unplanned.length} açık iş` : undefined}>
          {b.unplanned.map((j) => <Row key={j.id} to={`/servis/${j.id}`} title={j.customer} sub={[j.no, j.device, j.area, j.priority === 'URGENT' && 'Acil'].filter(Boolean).join(', ')} right={<button className="btn small" onClick={(e) => { e.preventDefault(); open(`plan:${j.id}`); }}>Planla</button>} />)}
          {!b.unplanned.length && <p className="muted">Açık işlerin hepsinin günü belli.</p>}
        </Card>
      </Page>
    );
  }
  return (
    <Page title="Takvim" sub={week} action={nav}>
      <div className="plan-grid" style={{ gridTemplateColumns: `132px repeat(7, minmax(132px, 1fr))` }}>
        <span className="plan-head" />
        {days.map((d) => <span key={iso(d)} className={`plan-head${iso(d) === today ? ' today' : ''}`}>{DAY.format(d)}</span>)}
        {rows.map((r) => [
          <span key={`n${r.id}`} className="plan-name">{r.name}<small>{b.planned.filter((j) => (j.technicianId ?? 0) === r.id).length || ''}</small></span>,
          ...days.map((d) => { const key = `${r.id}|${iso(d)}`; return (
            <div key={key} className={`plan-cell${drag.active === key ? ' over' : ''}${iso(d) === today ? ' today' : ''}`} {...drag.lane(key, false)}>
              {at(r.id, iso(d)).map((j) => <Card1 key={j.id} j={j} drag={done(j) ? undefined : drag.card(j.id)} />)}
            </div>); }),
        ])}
      </div>
      <section className={`plan-pool${drag.active === 'yok' ? ' over' : ''}`} {...drag.lane('yok', false)}>
        <h2>Günü belli olmayan işler <span>{b.unplanned.length}</span></h2>
        <p className="muted">Kartı bir güne ve teknisyene sürükleyin. Planı kaldırmak için kartı buraya geri bırakın. Saati servis kaydının sayfasından yazarsınız.</p>
        <div className="plan-pool-list">{b.unplanned.map((j) => <Card1 key={j.id} j={j} drag={drag.card(j.id)} />)}</div>
        {!b.unplanned.length && <p className="lane-empty">Açık işlerin hepsinin günü belli.</p>}
      </section>
    </Page>
  );
}
