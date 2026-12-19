import { useQueryClient } from '@tanstack/react-query';
import { FilterBox, groupBy } from '../../filter';
import { Fragment, useState } from 'react';
import { Link, useNavigate, useParams, useSearchParams } from 'react-router-dom';
import { type Me, type Option, useDefs, useGet, useSend } from '../../api';
import { Bars, Chart, Legend, monthLabel, seriesColor } from '../../charts';
import { day, duration, fold, num, today } from '../../format';
import { Card, Chips, ConfirmButton, Facts, FormPage, Loaded, Page, Row, Stat, useSub, useWide } from '../../ui';
import { useDrag } from '../../drag';
import { Avatar } from '../../inline';
import { Dropdown } from '../../select';
import { ExtraCard } from '../Extra';
import { Timeline } from '../plan/Timeline';
import { newKey } from '../plan/types';
import { projectFields, Slip } from './Projects';
import { late, TaskFlags, taskGroup, TaskTable } from './TaskTable';
import { type Category, PRIORITY_OPTIONS, type ProjectDetail, type Status, type Task, TONE } from './types';

type Tab = 'pano' | 'liste' | 'takvim' | 'ozet';

export function ProjectPage({ me }: { me: Me }) {
  const { id } = useParams();
  const q = useGet<ProjectDetail>(`/projects/${id}`);
  const tasks = useGet<Task[]>(`/tasks?projectId=${id}`);
  const customers = useGet<Option[]>('/lookup/customers', me.role === 'ADMIN' || me.role === 'OFFICE');
  const users = useGet<Option[]>('/lookup/technicians');
  const [params, setParams] = useSearchParams();
  const [sub, open] = useSub();
  const [text, setText] = useState('');
  const [by, setBy] = useState('');
  const [who, setWho] = useState('');
  const [priority, setPriority] = useState('');
  const [label, setLabel] = useState('');
  const [parents, setParents] = useState(false);
  const isWide = useWide();
  const types = useDefs('TASK_TYPE');
  const navigate = useNavigate();
  const send = useSend<{ id: number; created: number; updated: number }>('Kaydedildi');
  const d = q.data;
  if (!d || !tasks.data) return <Page title="Proje" back="/projeler"><Loaded q={q}>{() => null}</Loaded></Page>;
  const { project: p } = d.summary;
  const close = () => open(null);
  if (sub === 'duzenle' && customers.data && users.data)
    return <FormPage title="Projeyi düzenle" sub={p.key} busy={send.isPending} onClose={close} initial={{ ...p, memberIds: d.members.map((m) => m.id) }} fields={projectFields(customers.data, users.data, p)}
      onSubmit={(v) => send.mutate({ path: `/projects/${p.id}`, method: 'PUT', body: { ...v, key: p.key, version: p.version } }, { onSuccess: close })} />;
  if (sub === 'turler' && types.ready) return <FormPage title="Bu projede kullanılan iş türleri" busy={send.isPending} onClose={close} initial={{ typeIds: d.typeIds }} fields={[{ name: 'typeIds', label: 'İş türleri', type: 'multi', pick: types.active.map((x) => ({ id: x.id, label: x.name })), hint: 'Boş bırakırsanız hepsi kullanılır.' }]}
    onSubmit={(v) => send.mutate({ path: `/projects/${p.id}`, method: 'PUT', body: { ...p, memberIds: d.members.map((m) => m.id), typeIds: v.typeIds } }, { onSuccess: close })} />;
  if (sub === 'sablon') return <FormPage title="Şablon olarak kaydet" sub="İşler, süreleri, sırası ve durumlar kopyalanır. Yorum, dosya ve kişiler kopyalanmaz." busy={send.isPending} onClose={close} initial={{ name: p.name }} fields={[{ name: 'name', label: 'Şablonun adı', required: true }]}
    onSubmit={(v) => send.mutate({ path: `/templates/from-project/${p.id}`, body: v }, { onSuccess: (r) => navigate(`/sablonlar/${r.id}`, { replace: true }) })} />;
  if (sub === 'durumlar') return <StatusEditor statuses={d.statuses} busy={send.isPending} onClose={close} onSave={(s) => send.mutate({ path: `/projects/${p.id}/statuses`, method: 'PUT', body: s }, { onSuccess: close })} />;
  if (sub === 'bakim') return <FormPage title="Bakıma devret" sub="Proje kapanır ve rakamları donar. Bitmemiş işler açılacak bakım kaydına taşınır." submit="Devret" busy={send.isPending} onClose={close} initial={{ name: `${p.name} bakım`, key: `${p.key.slice(0, 8)}B` }}
    fields={[{ name: 'name', label: 'Bakım kaydının adı', required: true, half: true }, { name: 'key', label: 'Kısa kod', required: true, half: true }]} onSubmit={(v) => send.mutate({ path: `/projects/${p.id}/maintenance`, body: v }, { onSuccess: (r) => navigate(`/projeler/${r.id}`, { replace: true }) })} />;

  const tab = (params.get('t') ?? 'pano') as Tab;
  const all = tasks.data;
  const labels = [...new Set(all.flatMap((t) => t.labels.split(',').filter(Boolean)))].sort((a, b) => a.localeCompare(b, 'tr'));
  const rows = all.filter((t) => (parents || t.children === 0) && (!who || String(t.assigneeId ?? 0) === who) && (!priority || t.priority === priority) && (!label || t.labels.split(',').includes(label)) && fold(`${t.code} ${t.title} ${t.labels}`).includes(fold(text)));
  const people = [...new Map(all.filter((t) => t.assigneeId).map((t) => [t.assigneeId, t.assigneeName])).entries()];
  const filters = <FilterBox q={text} onQ={setText} placeholder="İş, kod, etiket ara" groups={[
    { label: 'Atanan', value: who, onChange: setWho, options: [['', 'Herkes'], [String(me.id), 'Benim'], ...people.filter(([x]) => x !== me.id).map(([x, n]): [string, string] => [String(x), n!]), ['0', 'Atanmamış']] },
    { label: 'Öncelik', value: priority, onChange: setPriority, options: [['', 'Tüm öncelikler'], ...PRIORITY_OPTIONS.map((o): [string, string] => [o.value, o.label])] },
    labels.length > 0 && { label: 'Etiket', value: label, onChange: setLabel, options: [['', 'Tüm etiketler'], ...labels.map((l): [string, string] => [l, l])] },
    all.some((t) => t.children > 0) && { label: 'Üst işler', value: parents ? '1' : '', onChange: (v: string) => setParents(v === '1'), options: [['', 'Gizli'], ['1', 'Görünür']] },
    tab === 'liste' && groupBy(by, setBy, [['kisi', 'Atanana göre'], ['durum', 'Duruma göre'], ['oncelik', 'Önceliğe göre']])]} />;
  return (
    <Page views={{ value: tab, onChange: (t: string) => setParams({ t }, { replace: true }), options: [['pano', 'Pano'], ['liste', 'Liste'], ['takvim', 'Takvim'], ['ozet', 'Özet']] }} title={p.name} sub={[p.key, p.kind === 'MAINTENANCE' ? 'Bakım' : null, p.customerTitle].filter(Boolean).join(', ')} back="/projeler" action={<>
      <Slip s={d.summary} />{d.manager && <button className="btn small" onClick={() => open('duzenle')}>Düzenle</button>}<Link className="btn small primary" to={`/isler/yeni?proje=${p.id}`}>İş ekle</Link></>}>
      {tab !== 'ozet' && filters}
      {tab === 'pano' && <Board rows={rows} statuses={d.statuses} wide={isWide} path={`/tasks?projectId=${id}`} />}
      {tab === 'liste' && <TaskTable rows={rows} csv={p.key} group={taskGroup(by)} />}
      {tab === 'takvim' && <Calendar rows={rows} all={all} />}
      {tab === 'ozet' && <Overview d={d} all={all} onOpen={open} sync={() => send.mutate({ path: `/projects/${p.id}/sync-plan` })} setStatus={(s) => send.mutate({ path: `/projects/${p.id}/status/${s}` })} />}
    </Page>
  );
}

/** Kartlar sürüklenir; telefonda durum düğmeyle seçilir ve iş kaydının içinden değişir. */
function Board({ rows, statuses, wide, path }: { rows: Task[]; statuses: Status[]; wide: boolean; path: string }) {
  const send = useSend();
  const client = useQueryClient();
  const [shown, setShown] = useState(String(statuses[0].id));
  // Biten sütunda en son bitenler üstte durur, elle sıralanmaz
  const inLane = (s: Status) => rows.filter((t) => t.statusId === s.id).sort((a, b) => (s.category === 'DONE' ? (b.doneAt ?? '').localeCompare(a.doneAt ?? '') : a.sort - b.sort));
  const drag = useDrag<number>((id, lane, before) => {
    const s = statuses.find((x) => x.id === lane)!;
    const t = rows.find((x) => x.id === id);
    if (!t || (s.category === 'DONE' && t.statusId === lane)) return;
    const others = inLane(s).filter((x) => x.id !== id);
    const i = before == null ? others.length : others.findIndex((x) => x.id === before);
    const [a, b] = [others[i - 1]?.sort, others[i]?.sort];
    const sort = s.category === 'DONE' || (a == null && b == null) ? t.sort : a == null ? b! - 1 : b == null ? a + 1 : (a + b) / 2;
    if (t.statusId === lane && sort === t.sort) return;
    // Kart hemen yerine oturur; sunucu kabul etmezse eski yerine döner
    client.setQueryData<Task[]>([path], (old) => old?.map((x) => (x.id === id ? { ...x, statusId: s.id, statusName: s.name, category: s.category, sort, doneAt: s.category === 'DONE' ? new Date().toISOString() : null } : x)));
    send.mutate({ path: `/tasks/${id}/move`, method: 'PUT', body: { statusId: s.id, sort } }, { onError: () => client.invalidateQueries({ queryKey: [path] }) });
  });
  return (
    <>
      {!wide && <Chips value={shown} onChange={setShown} options={statuses.map((s) => [String(s.id), s.name, rows.filter((t) => t.statusId === s.id).length])} />}
      <div className="board" style={{ gridTemplateColumns: wide ? `repeat(${statuses.length}, minmax(240px, 1fr))` : '1fr' }}>
        {statuses.filter((s) => wide || String(s.id) === shown).map((s) => {
          const items = inLane(s);
          return (
            <section key={s.id} className={drag.active === s.id ? `lane ${TONE[s.category]} over` : `lane ${TONE[s.category]}`} {...drag.lane(s.id, s.category !== 'DONE')}>
              <h2>{s.name}<span>{items.length}</span></h2>
              {items.slice(0, 60).map((t) => <Fragment key={t.id}>{drag.line(s.id, t.id)}
                <Link to={`/isler/${t.id}`} className="ticket" {...drag.card(t.id)}>
                  <b>{t.title}</b><span className="flags"><TaskFlags t={t} />{t.dueOn && t.category !== 'DONE' && <span className={late(t) ? 'badge red' : 'badge gray'}>{day(t.dueOn)}</span>}</span>
                  <span className="ticket-foot"><small>{[t.code, t.effort && `${num(t.effort)} gün`, t.comments && `${t.comments} yorum`, t.files && `${t.files} dosya`].filter(Boolean).join(', ')}</small><Avatar name={t.assigneeName} /></span>
                </Link></Fragment>)}
              {drag.line(s.id, null)}
              {!items.length && drag.active !== s.id && <p className="lane-empty">İş yok</p>}
              {items.length > 60 && <p className="muted">{items.length - 60} iş daha, Liste görünümünden bakın.</p>}
            </section>
          );
        })}
      </div>
    </>
  );
}

const CATEGORY: [Category, string, number][] = [['TODO', 'Bekleyen', 3], ['DOING', 'Süren', 0], ['DONE', 'Biten', 2]];
function Calendar({ rows, all }: { rows: Task[]; all: Task[] }) {
  const navigate = useNavigate();
  const dated = rows.filter((t) => (t.startOn ?? t.plannedStart) && (t.dueOn ?? t.plannedFinish));
  if (!dated.length) return <div className="card hint">Takvimde görünmesi için işlere başlangıç ve son tarih girin.</div>;
  const from = (t: Task) => (t.startOn ?? t.plannedStart)!;
  const to = (t: Task) => (t.dueOn ?? t.plannedFinish)!;
  const color = (c: Category) => seriesColor(CATEGORY.find(([k]) => k === c)![2]);
  return <Timeline start={dated.map(from).sort()[0]} finish={dated.map(to).sort().at(-1)!} toolbar={<Legend series={CATEGORY.map(([k, name]) => ({ key: k, name, color: color(k) }))} />}
    lines={dated.sort((a, b) => from(a).localeCompare(from(b))).map((t) => ({ key: String(t.id), name: t.title, sub: t.code, group: all.find((x) => x.id === t.parentId)?.title ?? null, onClick: () => navigate(`/isler/${t.id}`),
      bars: [{ start: from(t), finish: to(t) < from(t) ? from(t) : to(t), color: color(t.category), text: t.assigneeName ?? '', tip: `${t.statusName}${late(t) ? ', gecikti' : ''}` }] }))} />;
}

function Overview({ d, all, onOpen, sync, setStatus }: { d: ProjectDetail; all: Task[]; onOpen: (s: string) => void; sync: () => void; setStatus: (s: string) => void }) {
  const { project: p, progress, minutes } = d.summary;
  const leaf = all.filter((t) => t.children === 0);
  const size = (t: Task) => t.effort || 1;
  const total = leaf.reduce((s, t) => s + size(t), 0);
  const months: string[] = [];
  const first = leaf.map((t) => t.plannedStart ?? t.startOn ?? t.createdAt.slice(0, 10)).sort()[0];
  const last = [today(), ...leaf.map((t) => t.plannedFinish ?? t.dueOn ?? '')].sort().at(-1)!;
  for (let m = first?.slice(0, 7); m && m <= last.slice(0, 7) && months.length < 60; ) { months.push(m); const [y, n] = m.split('-').map(Number); m = n === 12 ? `${y + 1}-01` : `${y}-${String(n + 1).padStart(2, '0')}`; }
  const planned = leaf.some((t) => t.plannedFinish);
  const share = (f: (t: Task) => string | null | undefined, m: string) => leaf.reduce((s, t) => { const x = f(t); return x && x.slice(0, 7) <= m ? s + size(t) : s; }, 0) / (total || 1);
  const load = new Map<string, { open: number; done: number }>();
  leaf.forEach((t) => { const k = t.assigneeName ?? 'Atanmamış'; const x = load.get(k) ?? { open: 0, done: 0 }; x[t.category === 'DONE' ? 'done' : 'open'] += size(t); load.set(k, x); });
  const most = Math.max(1, ...[...load.values()].map((x) => x.open));
  const orphan = p.status === 'ACTIVE' ? leaf.filter((t) => t.planItem && !t.assigneeId && t.category !== 'DONE').length : 0;
  return (
    <>
      {d.manager && orphan > 0 && <div className="notice">{orphan} işin sahibi yok: planda seçilen kişinin giriş hesabı bağlı değil. <Link to="/calisanlar"><u>Çalışan kartından</u></Link> hesabı bağlayın, sonra aşağıdan "Plandaki değişikliği al" deyin.</div>}
      <div className="stats">
        <Stat label="Biten" value={`%${Math.round(progress.actual * 100)}`} hint={progress.planned != null && `Planda %${Math.round(progress.planned * 100)} olmalıydı`} />
        <Stat label="Plana göre" value={progress.slipDays == null ? '–' : progress.slipDays > 0 ? `${progress.slipDays} gün geride` : progress.slipDays < 0 ? `${-progress.slipDays} gün önde` : 'Planında'} alert={(progress.slipDays ?? 0) > 0} />
        <Stat label="Açık iş" value={d.summary.open} hint={`${d.summary.total} işten`} /><Stat label="Geciken" value={d.summary.overdue} alert={d.summary.overdue > 0} /><Stat label="Harcanan süre" value={minutes ? duration(minutes) : '–'} />
      </div>
      <div className="grid main">
        <div className="stack">
          {months.length > 1 && <Card title="Planlanan ve gerçekleşen" sub="Biten işin toplam içindeki payı"><Chart kind="area" max={1} height={260} format={(v) => `%${Math.round(v * 100)}`} series={[...(planned ? [{ key: 'p', name: 'Planlanan', color: seriesColor(0) }] : []), { key: 'g', name: 'Gerçekleşen', color: seriesColor(2) }]}
            data={months.filter((m) => planned || m <= today().slice(0, 7)).map((m) => ({ label: monthLabel(m), title: monthLabel(m, true), values: { p: share((t) => t.plannedFinish, m), g: m <= today().slice(0, 7) ? share((t) => t.doneAt, m) : NaN } }))} /></Card>}
          <Card title="Kimin üzerinde ne kadar iş var?" sub="Açık işler, adam-gün"><Bars max={most} format={num} rows={[...load.entries()].sort((a, b) => b[1].open - a[1].open).map(([k, x]) => ({ key: k, label: k, note: `${num(x.done)} gün bitti`, value: x.open }))} /></Card>
        </div>
        <div className="stack">
          <Card title="Proje"><Facts items={[['Müşteri', p.customerTitle], ['Başlangıç', p.startOn && day(p.startOn)], ['Hedef bitiş', p.dueOn && day(p.dueOn)], ['Ekip', d.members.map((m) => m.name).join(', ')], ['Açıklama', p.description]]} />
            {d.related.map((r) => <Row key={r.id} to={`/projeler/${r.id}`} title={r.name} sub={r.id === p.sourceId ? 'Geldiği proje' : 'Bakım kaydı'} right="›" />)}</Card>
          <ExtraCard entity="PROJECT" id={p.id} readOnly={!d.manager} />
          {d.manager && <Card title="Yönetim">
            {p.planId && <><Row to={`/planlar/detay/${p.planId}`} title={p.planName} sub="Dayandığı plan" right="›" /><div className="actions"><ConfirmButton label="Plandaki değişikliği al" confirm="Güncelle" question="Plana yeni eklenen paketler iş olarak açılır, mevcut işlerin plan tarihleri yenilenir. Durum, atama ve elle değiştirdiğiniz tarihler korunur." onConfirm={sync} /></div></>}
            <Row onClick={() => onOpen('durumlar')} title="Durum akışı" sub={d.statuses.map((s) => s.name).join(', ')} right="›" />
            <Row onClick={() => onOpen('turler')} title="İş türleri" sub={d.typeIds.length ? `${d.typeIds.length} tür seçili` : 'Hepsi kullanılıyor'} right="›" />
            <Row onClick={() => onOpen('sablon')} title="Şablon olarak kaydet" sub="Benzer projeleri tek ekranda açmak için" right="›" />
            {p.status === 'ACTIVE' && p.kind === 'PROJECT' && <Row onClick={() => onOpen('bakim')} title="Bakıma devret" sub="Projeyi kapat, açık işleri bakım kaydına taşı" right="›" />}
            <div className="actions">{p.status === 'ACTIVE' ? <ConfirmButton label="Projeyi kapat" confirm="Kapat" question="Proje biten projelere geçer. İstediğinizde yeniden açabilirsiniz." onConfirm={() => setStatus('DONE')} /> : <button className="btn" onClick={() => setStatus('ACTIVE')}>Yeniden aç</button>}</div>
          </Card>}
        </div>
      </div>
    </>
  );
}

function StatusEditor({ statuses, busy, onSave, onClose }: { statuses: Status[]; busy: boolean; onSave: (s: { id: number | null; name: string; category: Category }[]) => void; onClose: () => void }) {
  const [list, setList] = useState(() => statuses.map((s) => ({ k: newKey(), id: s.id as number | null, name: s.name, category: s.category })));
  const set = (k: string, x: Partial<(typeof list)[number]>) => setList(list.map((s) => (s.k === k ? { ...s, ...x } : s)));
  const swap = (i: number) => { const n = [...list]; [n[i - 1], n[i]] = [n[i], n[i - 1]]; setList(n); };
  return (
    <Page title="Durum akışı" sub="Panodaki sütunlar" onBack={onClose} narrow>
      <Card>{list.map((s, i) => (
        <div className="status-line" key={s.k}>
          <input aria-label="Durum adı" value={s.name} onChange={(e) => set(s.k, { name: e.target.value })} />
          <Dropdown label="Anlamı" value={s.category} onChange={(v) => set(s.k, { category: v as Category })} options={[{ id: 'TODO', label: 'Bekliyor', tone: 'gray' }, { id: 'DOING', label: 'Sürüyor', tone: 'blue' }, { id: 'DONE', label: 'Bitti sayılır', tone: 'green' }]} />
          <button className="btn small" disabled={i === 0} onClick={() => swap(i)}>Yukarı</button><button className="btn small quiet" disabled={list.length < 3} onClick={() => setList(list.filter((x) => x.k !== s.k))}>Sil</button>
        </div>
      ))}<div className="actions"><button className="btn" disabled={list.length >= 12} onClick={() => setList([...list.slice(0, -1), { k: newKey(), id: null, name: 'Yeni durum', category: 'DOING' }, ...list.slice(-1)])}>Durum ekle</button></div></Card>
      <div className="dock"><button className="btn" onClick={onClose}>Vazgeç</button><button className="btn primary" disabled={busy || list.some((s) => !s.name.trim())} onClick={() => onSave(list.map(({ id, name, category }) => ({ id, name, category })))}>Kaydet</button></div>
    </Page>
  );
}
