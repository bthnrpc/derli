import { useRef, useState } from 'react';
import { FilterBox, groupBy } from '../../filter';
import { Avatar, EditArea, EditList, EditTitle, InputRow, PickRow, ReadRow } from '../../inline';
import { Link, useNavigate, useParams, useSearchParams } from 'react-router-dom';
import { type Me, type Option, useDefs, useGet, useSend } from '../../api';
import { day, duration, fold, moment, num, today } from '../../format';
import { Card, ConfirmButton, type FieldSpec, FormPage, Loaded, Page, Row, useSub, type Values } from '../../ui';
import { RecordSide } from '../Collab';
import { PickButton } from '../../select';
import { ExtraCard } from '../Extra';
import { late, taskGroup, TaskTable } from './TaskTable';
import { type Priority, PRIORITY, PRIORITY_OPTIONS, type ProjectDetail, type Summary, type Task, type TaskDetail, TONE } from './types';

export function MyTasks() {
  const [scope, setScope] = useState<'mine' | 'all'>('mine');
  const [f, setF] = useState<'hepsi' | 'geciken' | 'hafta'>('hepsi');
  const [q, setQ] = useState('');
  const [by, setBy] = useState('');
  const list = useGet<Task[]>(scope === 'mine' ? '/tasks?mine=true' : '/tasks');
  const week = new Date(Date.now() + 7 * 86_400_000).toLocaleDateString('sv-SE');
  const test = { hepsi: () => true, geciken: late, hafta: (t: Task) => !!t.dueOn && t.dueOn <= week };
  const base = (list.data ?? []).filter((t) => t.category !== 'DONE' && t.children === 0 && fold(`${t.code} ${t.title} ${t.projectName} ${t.labels}`).includes(fold(q)));
  const rows = base.filter(test[f]).sort((a, b) => Number(a.blocked) - Number(b.blocked) || (a.dueOn ?? '9').localeCompare(b.dueOn ?? '9'));
  return (
    <Page title="İşlerim" sub="Yapılabilecek olanlar üstte" action={<Link className="btn primary small" to="/isler/yeni">İş ekle</Link>}>
      <FilterBox q={q} onQ={setQ} placeholder="İş, proje, etiket ara" groups={[{ label: 'Kimin işi', value: scope, onChange: setScope, base: 'all', options: [['mine', 'Bana atanan'], ['all', 'Tüm projeler']] }, { label: 'Son tarih', value: f, onChange: setF, options: [['hepsi', 'Hepsi', base.length], ['geciken', 'Geciken', base.filter(late).length], ['hafta', 'Bu hafta', base.filter(test.hafta).length]] }, groupBy(by, setBy, [['proje', 'Projeye göre'], ['durum', 'Duruma göre'], ['oncelik', 'Önceliğe göre']])]} />
      <Loaded q={list}>{() => <TaskTable rows={rows} showProject group={taskGroup(by)} csv="islerim" empty={scope === 'mine' ? 'Üzerinizde açık iş yok.' : 'Açık iş yok.'} />}</Loaded>
    </Page>
  );
}

function useTaskForm(projectId: number | null, self?: number, keepType?: string) {
  const types = useDefs('TASK_TYPE');
  const project = useGet<ProjectDetail>(`/projects/${projectId}`, !!projectId);
  const tasks = useGet<Task[]>(`/tasks?projectId=${projectId}`, !!projectId);
  const users = useGet<Option[]>('/lookup/technicians');
  const members = project.data?.manager ? (users.data ?? []) : (project.data?.members.map((m) => ({ id: m.id, label: m.name })) ?? []);
  const fields: FieldSpec[] = [
    { name: 'title', label: 'Ne yapılacak?', required: true }, { name: 'description', label: 'Açıklama', type: 'area' },
    { name: 'assigneeId', label: 'Kim yapacak?', type: 'pick', pick: members },
    { name: 'typeId', label: 'Tür', type: 'select', half: true, options: types.options.filter((o) => !project.data?.typeIds.length || project.data.typeIds.includes(Number(o.value)) || o.value === keepType) }, { name: 'priority', label: 'Öncelik', type: 'select', half: true, options: PRIORITY_OPTIONS },
    { name: 'statusId', label: 'Durum', type: 'select', half: true, options: project.data?.statuses.map((s) => ({ value: String(s.id), label: s.name })) ?? [] }, { name: 'effort', label: 'Büyüklük (adam-gün)', type: 'number', half: true },
    { name: 'startOn', label: 'Başlangıç', type: 'date', half: true, section: 'Zaman' }, { name: 'dueOn', label: 'Son tarih', type: 'date', half: true },
    { name: 'progress', label: 'Yüzde kaçı bitti?', type: 'int', half: true, quick: ['0', '25', '50', '75'].map((v) => ({ value: v, label: `%${v}` })) }, { name: 'labels', label: 'Etiketler', half: true, hint: 'Virgülle ayırın.' },
    { name: 'parentId', label: 'Hangi işin altında?', type: 'pick', section: 'Bağlantı', pick: (tasks.data ?? []).filter((t) => t.id !== self).map((t) => ({ id: t.id, label: `${t.code} ${t.title}` })) },
  ];
  const body = (v: Values) => ({ ...v, typeId: Number(v.typeId), statusId: Number(v.statusId), progress: v.progress ?? 0, labels: (v.labels ?? '').split(',').map((x: string) => x.trim()).filter(Boolean) });
  return { ready: types.ready && !!project.data && !!tasks.data && !!users.data, fields, body, project: project.data, tasks: tasks.data ?? [] };
}

export function NewTask({ me }: { me: Me }) {
  const [params] = useSearchParams();
  const navigate = useNavigate();
  const projects = useGet<Summary[]>('/projects');
  const [projectId, setProject] = useState(Number(params.get('proje')) || null);
  const form = useTaskForm(projectId);
  const send = useSend<{ id: number }>('İş açıldı');
  if (!projectId) {
    const active = (projects.data ?? []).filter((s) => s.project.status === 'ACTIVE');
    return <Page title="Hangi projeye?" back="/islerim" narrow><Loaded q={projects}>{() => active.length ? <Card>{active.map((s) => <Row key={s.project.id} onClick={() => setProject(s.project.id)} title={s.project.name} sub={s.project.key} right="›" />)}</Card> : <div className="card hint">Önce bir proje açılmalı.</div>}</Loaded></Page>;
  }
  if (!form.ready) return null;
  const mine = me.role !== 'ADMIN' && me.role !== 'OFFICE';
  return <FormPage title="Yeni iş" sub={form.project!.summary.project.name} submit="İşi aç" busy={send.isPending} onClose={() => navigate(-1)} fields={form.fields.filter((f) => f.name !== 'progress')} initial={{ priority: 'NORMAL', parentId: Number(params.get('ust')) || null, assigneeId: mine ? me.id : null }}
    onSubmit={(v) => send.mutate({ path: '/tasks', body: { projectId, ...form.body(v) } }, { onSuccess: (r) => navigate(`/isler/${r.id}`, { replace: true }) })} />;
}

export function TaskPage({ me }: { me: Me }) {
  const { id } = useParams();
  const q = useGet<TaskDetail>(`/tasks/${id}`);
  return q.data && q.data.task.id === Number(id) ? <Detail d={q.data} me={me} /> : <Page title="İş" back="/islerim"><Loaded q={q}>{() => null}</Loaded></Page>;
}

const LINK: [string, string][] = [['BLOCKS', 'Bu iş bitmeden o iş bitemez'], ['BLOCKED_BY', 'O iş bitmeden bu iş bitemez'], ['RELATES', 'İlişkili'], ['DUPLICATES', 'Aynı iş']];
const linkText = (l: TaskDetail['links'][number]) => (l.kind === 'BLOCKS' ? (l.outgoing ? 'Bunu bekliyor' : 'Önce bu bitmeli') : l.kind === 'RELATES' ? 'İlişkili' : 'Aynı iş');

function Detail({ d, me }: { d: TaskDetail; me: Me }) {
  const t = d.task;
  const base = `/tasks/${t.id}`;
  const navigate = useNavigate();
  const [sub, open] = useSub();
  const form = useTaskForm(t.projectId, t.id, String(t.typeId));
  const types = useDefs('TASK_TYPE');
  const send = useSend('Kaydedildi');
  const quiet = useSend();
  const close = () => open(null);
  const manager = me.role === 'ADMIN' || me.role === 'OFFICE';
  const run = (path: string, method = 'POST', body: unknown = {}, done?: () => void) => send.mutate({ path: base + path, method, body }, { onSuccess: done });
  // Art arda yapılan değişiklikler birbirini ezmesin: son gönderilen hal, sunucudan yenisi gelene kadar burada tutulur
  const fresh = { version: t.version, parentId: t.parentId, title: t.title, description: d.description, typeId: t.typeId, priority: t.priority, statusId: t.statusId, assigneeId: t.assigneeId, startOn: t.startOn, dueOn: t.dueOn,
    effort: t.effort, progress: t.progress, labels: t.labels.split(',').filter(Boolean) };
  const latest = useRef(fresh);
  if (!quiet.isPending && t.version >= latest.current.version) latest.current = fresh;
  const patch = (p: Partial<typeof fresh>) => {
    const body = { ...latest.current, ...p };
    quiet.mutate({ path: base, method: 'PUT', body }, { onSuccess: () => { latest.current = { ...body, version: body.version + 1 }; }, onError: () => { latest.current = fresh; } });
  };
  const busy = quiet.isPending || !form.ready;
  const pick = (name: string) => (form.fields.find((f) => f.name === name)?.options ?? []).map((o) => ({ id: o.value, label: o.label }));
  const people = (form.fields.find((f) => f.name === 'assigneeId')?.pick ?? []) as { id: number; label: string }[];
  if (sub === 'sure') return <FormPage title="Süre ekle" sub={`${t.code} ${t.title}`} busy={send.isPending} onClose={close} initial={{ date: today(), minutes: 60 }} onSubmit={(v) => run('/work', 'POST', v, close)}
    fields={[{ name: 'minutes', label: 'Süre (dakika)', type: 'int', required: true, quick: ['30', '60', '120', '240', '480'].map((v) => ({ value: v, label: duration(Number(v)) })) }, { name: 'date', label: 'Tarih', type: 'date', required: true }, { name: 'note', label: 'Not' }]} />;
  if (sub === 'bag') return <FormPage title="İş bağla" sub={`${t.code} ${t.title}`} submit="Bağla" busy={send.isPending} onClose={close} onSubmit={(v) => run('/links', 'POST', v, close)}
    fields={[{ name: 'kind', label: 'Nasıl bağlı?', type: 'select', options: LINK.map(([value, label]) => ({ value, label })) }, { name: 'otherId', label: 'Hangi iş?', type: 'pick', required: true, pick: form.tasks.filter((x) => x.id !== t.id).map((x) => ({ id: x.id, label: `${x.code} ${x.title}`, hint: x.statusName })) }]} />;
  const spent = d.work.reduce((s, w) => s + w.minutes, 0);
  return (
    <Page title={<EditTitle value={t.title} disabled={busy} onSave={(title) => patch({ title })} />} sub={<><Link to={`/projeler/${t.projectId}`}><u>{t.projectName}</u></Link>, {t.code}{d.parent && <>, üst iş <Link to={`/isler/${d.parent.id}`}><u>{d.parent.title}</u></Link></>}</>} back={`/projeler/${t.projectId}`} action={<>
      <PickButton title="Durum" className={`btn small status ${TONE[t.category]}`} disabled={send.isPending} value={[t.statusId]} options={d.statuses.map((x) => ({ id: x.id, label: x.name, tone: TONE[x.category] }))} onPick={(v) => v !== t.statusId && run('/move', 'PUT', { statusId: v })}>{d.statuses.find((x) => x.id === t.statusId)?.name ?? 'Durum'}<svg viewBox="0 0 20 20" width="16" height="16" aria-hidden="true"><path d="M5 7.5l5 5 5-5" fill="none" stroke="currentColor" strokeWidth="1.8" strokeLinecap="round" strokeLinejoin="round" /></svg></PickButton>
      <button className="btn small quiet" onClick={() => run('/watch')}>{d.watching ? 'Takibi bırak' : 'Takip et'}</button></>}>
      {t.blocked && t.category !== 'DONE' && <div className="notice">Önce şu iş bitmeli: {d.links.filter((l) => l.kind === 'BLOCKS' && !l.outgoing && l.category !== 'DONE').map((l) => <Link key={l.id} to={`/isler/${l.taskId}`}><u>{l.code} {l.title}</u> </Link>)}</div>}
      <div className="grid main">
        <div className="stack">
          <Card title="Açıklama"><EditArea label="Açıklama" value={d.description} empty="Açıklama eklemek için tıklayın" disabled={busy} onSave={(description) => patch({ description })} /></Card>
          <Card title="Bilgiler" sub="Değiştirmek için üzerine tıklayın"><EditList>
            <PickRow label="Atanan" disabled={busy} value={t.assigneeId} options={[{ id: '', label: 'Atanmamış' }, ...(people.some((p) => p.id === me.id) ? [{ id: me.id, label: 'Bana ata' }] : []), ...people.filter((p) => p.id !== me.id)]} onPick={(v) => patch({ assigneeId: v ? Number(v) : null })}><span className="who"><Avatar name={t.assigneeName} />{t.assigneeName ?? 'Atanmamış'}</span></PickRow>
            <PickRow label="Öncelik" disabled={busy} value={t.priority} options={PRIORITY_OPTIONS.map((o) => ({ id: o.value, label: o.label, tone: PRIORITY[o.value][1] }))} onPick={(v) => patch({ priority: v as Priority })}><span className={`badge ${PRIORITY[t.priority][1]}`}>{PRIORITY[t.priority][0]}</span></PickRow>
            <PickRow label="Tür" disabled={busy} value={String(t.typeId)} options={pick('typeId')} onPick={(v) => patch({ typeId: Number(v) })}>{types.name(t.typeId)}</PickRow>
            <InputRow label="Başlangıç" type="date" disabled={busy} value={t.startOn} onSave={(v) => patch({ startOn: v as string | null })}>{t.startOn && day(t.startOn)}</InputRow>
            <InputRow label="Son tarih" type="date" disabled={busy} value={t.dueOn} onSave={(v) => patch({ dueOn: v as string | null })}>{t.dueOn && <span className={late(t) ? 'neg' : ''}>{day(t.dueOn)}</span>}</InputRow>
            <InputRow label="Büyüklük" type="number" disabled={busy} value={t.effort} onSave={(v) => patch({ effort: v as number | null })}>{t.effort && `${num(t.effort)} adam-gün`}</InputRow>
            {t.category !== 'DONE' && <InputRow label="Yüzde kaçı bitti" type="number" disabled={busy} value={t.progress} onSave={(v) => patch({ progress: Math.max(0, Math.min(99, Math.round(Number(v ?? 0)))) })}>{`%${t.progress}`}</InputRow>}
            <InputRow label="Etiketler" disabled={busy} value={t.labels.split(',').join(', ')} onSave={(v) => patch({ labels: String(v ?? '').split(',').map((x) => x.trim()).filter(Boolean) })}>{t.labels && <span className="tags">{t.labels.split(',').map((l) => <span className="tag" key={l}>{l}</span>)}</span>}</InputRow>
            <PickRow label="Üst iş" disabled={busy} value={t.parentId} options={[{ id: '', label: 'Yok' }, ...form.tasks.filter((x) => x.id !== t.id).map((x) => ({ id: x.id, label: x.title, hint: x.code }))]} onPick={(v) => patch({ parentId: v ? Number(v) : null })}>{d.parent?.title ?? <span className="muted">Yok</span>}</PickRow>
            <ReadRow label="Harcanan süre"><span className="inline">{spent ? duration(spent) : 'Girilmedi'}<button className="btn small" onClick={() => open('sure')}>Süre ekle</button></span></ReadRow>
            <ReadRow label="Plandaki bitiş">{t.plannedFinish && t.plannedFinish !== t.dueOn && day(t.plannedFinish)}</ReadRow><ReadRow label="Açan">{t.reporterName}, {moment(t.createdAt)}</ReadRow><ReadRow label="Bitiş">{t.doneAt && moment(t.doneAt)}</ReadRow>
          </EditList>
            {d.work.map((w) => <Row key={w.id} title={duration(w.minutes)} sub={[w.userName, day(w.date), w.note].filter(Boolean).join(', ')} right={(manager || w.userId === me.id) && <ConfirmButton className="btn small quiet" label="Sil" confirm="Sil" question={`${duration(w.minutes)} çalışma silinsin mi?`} onConfirm={() => run(`/work/${w.id}`, 'DELETE')} />} />)}
          </Card>
          <div className="grid two">
          <Card title="Alt işler" sub={d.children.length ? `${d.children.filter((c) => c.category === 'DONE').length}/${d.children.length} bitti` : undefined} action={<Link className="btn small" to={`/isler/yeni?proje=${t.projectId}&ust=${t.id}`}>Ekle</Link>}>
            {d.children.map((c) => <Row key={c.id} to={`/isler/${c.id}`} title={c.title} sub={[c.code, c.assigneeName ?? 'Atanmamış', c.dueOn && day(c.dueOn)].filter(Boolean).join(', ')} right={<span className={`badge ${TONE[c.category]}`}>{c.statusName}</span>} />)}
            {!d.children.length && <p className="muted">Alt iş yok.</p>}
          </Card>
          <Card title="Bağlı işler" action={<button className="btn small" onClick={() => open('bag')}>Bağla</button>}>
            {d.links.map((l) => <Row key={l.id} title={<Link to={`/isler/${l.taskId}`}><u>{l.code} {l.title}</u></Link>} sub={linkText(l)} right={<><span className={`badge ${TONE[l.category]}`}>{l.statusName}</span><ConfirmButton className="btn small quiet" label="Kaldır" confirm="Kaldır" question={`${l.code} ile bağ kaldırılsın mı?`} onConfirm={() => run(`/links/${l.id}`, 'DELETE')} /></>} />)}
            {!d.links.length && <p className="muted">Başka bir işe bağlı değil.</p>}
          </Card>
          </div>
          <ExtraCard entity="TASK" id={t.id} />
          {manager && <ConfirmButton className="btn quiet danger" label="İşi sil" confirm="Sil" question={`${t.code} kalıcı olarak silinecek.`} onConfirm={() => send.mutate({ path: base, method: 'DELETE' }, { onSuccess: () => navigate(`/projeler/${t.projectId}`, { replace: true }) })} />}
        </div>
        <RecordSide entity="TASK" id={t.id} />
      </div>
    </Page>
  );
}
