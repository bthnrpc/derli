import { useState } from 'react';
import { Link, useNavigate, useParams } from 'react-router-dom';
import { useDefs, useGet, useSend } from '../../api';
import { num } from '../../format';
import { Card, ConfirmButton, type FieldSpec, FormPage, Loaded, Page, useSub, Tabs } from '../../ui';
import { Dropdown } from '../../select';
import { newKey } from '../plan/types';
import { type Category, PRIORITY, PRIORITY_OPTIONS, type Priority } from './types';

export interface TemplateTask { key: string; title: string; description?: string | null; typeId?: number | null; role?: string | null; parentKey?: string | null; startDay: number; days: number; effort?: number | null; priority?: Priority | null; after?: string[] | null; labels?: string[] | null }
export interface TemplateData { statuses: { name: string; category: Category }[]; typeIds: number[]; tasks: TemplateTask[] }
export interface Template { id: number; name: string; description: string | null; isDefault: boolean; active: boolean; data: TemplateData }
export const rolesOf = (t: Template) => [...new Set(t.data.tasks.map((x) => x.role).filter((r): r is string => !!r))];
const lengthOf = (t: TemplateData) => Math.max(0, ...t.tasks.map((x) => x.startDay + x.days));

export function Templates() {
  const q = useGet<Template[]>('/templates');
  return (
    <Page title="Proje şablonları" sub="Hazır işleri, sırası ve görevlileriyle bir kez tanımlayın, projeyi tek ekranda açın" action={<Link className="btn primary small" to="/sablonlar/yeni">Yeni şablon</Link>}>
      <Loaded q={q}>{(r) => <div className="tiles">{r.map((t) => (
        <article className="card tile" key={t.id}>
          <div className="tile-head"><h2>{t.name}</h2>{t.isDefault ? <span className="badge blue">Varsayılan</span> : !t.active && <span className="badge gray">Pasif</span>}</div>
          <p className="muted">{t.description}</p>
          <p>{t.data.tasks.length ? <><b>{t.data.tasks.length} hazır iş</b>, {lengthOf(t.data)} iş günü</> : 'Hazır iş yok'}</p>
          <p className="muted">{t.data.statuses.map((s) => s.name).join(' → ')}</p>
          <div className="actions">{t.active && <Link className="btn small primary" to={`/projeler/yeni?sablon=${t.id}`}>Proje aç</Link>}<Link className="btn small" to={`/sablonlar/${t.id}`}>Düzenle</Link></div>
        </article>
      ))}</div>}</Loaded>
      <p className="muted">Biten iyi bir projeniz varsa, projenin Özet sekmesinden "Şablon olarak kaydet" deyin.</p>
    </Page>
  );
}

const EMPTY: TemplateData = { statuses: [{ name: 'Yapılacak', category: 'TODO' }, { name: 'Sürüyor', category: 'DOING' }, { name: 'Bitti', category: 'DONE' }], typeIds: [], tasks: [] };

export function TemplatePage() {
  const { id } = useParams();
  const q = useGet<Template>(`/templates/${id}`, id !== 'yeni');
  if (id === 'yeni') return <Editor t={null} />;
  return q.data ? <Editor key={q.data.id} t={q.data} /> : <Page title="Şablon" back="/sablonlar"><Loaded q={q}>{() => null}</Loaded></Page>;
}

function Editor({ t }: { t: Template | null }) {
  const navigate = useNavigate();
  const types = useDefs('TASK_TYPE');
  const send = useSend<{ id: number }>('Şablon kaydedildi');
  const [head, setHead] = useState({ name: t?.name ?? '', description: t?.description ?? '', isDefault: t?.isDefault ?? false, active: t?.active ?? true });
  const [data, setData] = useState<TemplateData>(t?.data ?? EMPTY);
  const [tab, setTab] = useState<'isler' | 'durumlar' | 'genel'>(t ? 'isler' : 'genel');
  const [sub, open] = useSub();
  const tasks = data.tasks;
  if (sub?.startsWith('is:') && types.ready) {
    const key = sub.slice(3);
    const x = tasks.find((k) => k.key === key);
    const last = tasks.at(-1);
    const others = tasks.filter((k) => k.key !== key).map((k) => ({ id: k.key, label: k.title }));
    const roles = [...new Set(tasks.map((k) => k.role).filter((r): r is string => !!r))];
    const fields: FieldSpec[] = [
      { name: 'title', label: 'Ne yapılacak?', required: true }, { name: 'description', label: 'Açıklama', type: 'area' },
      { name: 'role', label: 'Hangi görev yapacak?', hint: 'Kişi değil görev yazın: Saha teknisyeni, Mimar gibi. Proje açarken bu göreve kişi seçersiniz.', quick: roles.slice(0, 8).map((r) => ({ value: r, label: r })) },
      { name: 'startDay', label: 'Kaçıncı iş gününde başlar?', type: 'int', required: true, half: true, section: 'Zaman', hint: '1 = projenin ilk günü' }, { name: 'days', label: 'Kaç iş günü sürer?', type: 'int', required: true, half: true },
      { name: 'effort', label: 'Büyüklük (adam-gün)', type: 'number', half: true }, { name: 'priority', label: 'Öncelik', type: 'select', half: true, options: PRIORITY_OPTIONS },
      { name: 'after', label: 'Önce hangi işler bitmeli?', type: 'multi', pick: others, section: 'Bağlantı' }, { name: 'parentKey', label: 'Hangi işin altında?', type: 'pick', pick: others },
      { name: 'typeId', label: 'İş türü', type: 'select', half: true, options: [{ value: '', label: 'Listenin ilki' }, ...types.options] }, { name: 'labels', label: 'Etiketler', half: true, hint: 'Virgülle ayırın.' },
    ];
    return <FormPage title={x ? x.title : 'Hazır iş ekle'} submit="Tamam" onClose={() => open(null)} fields={fields}
      initial={x ? { ...x, startDay: x.startDay + 1, labels: x.labels?.join(', ') } : { startDay: last ? last.startDay + last.days + 1 : 1, days: 1, priority: 'NORMAL', after: last ? [last.key] : [] }}
      extra={x && <div className="actions"><button className="btn danger" onClick={() => { setData({ ...data, tasks: tasks.filter((k) => k.key !== key).map((k) => ({ ...k, parentKey: k.parentKey === key ? null : k.parentKey, after: (k.after ?? []).filter((a) => a !== key) })) }); open(null); }}>İşi çıkar</button></div>}
      onSubmit={(v) => {
        const next: TemplateTask = { key: x?.key ?? newKey(), title: v.title, description: v.description, role: v.role, startDay: Math.max(0, v.startDay - 1), days: Math.max(1, v.days), effort: v.effort, priority: v.priority, after: v.after, parentKey: v.parentKey, typeId: v.typeId ? Number(v.typeId) : null, labels: (v.labels ?? '').split(',').map((l: string) => l.trim()).filter(Boolean) };
        setData({ ...data, tasks: x ? tasks.map((k) => (k.key === key ? next : k)) : [...tasks, next] });
        open(null);
      }} />;
  }
  if (sub === 'turler' && types.ready) return <FormPage title="Kullanılacak iş türleri" submit="Tamam" onClose={() => open(null)} initial={{ typeIds: data.typeIds }} fields={[{ name: 'typeIds', label: 'İş türleri', type: 'multi', pick: types.active.map((d) => ({ id: d.id, label: d.name })), hint: 'Boş bırakırsanız hepsi kullanılır. Yeni tür Ayarlar, Projeler bölümünden eklenir.' }]} onSubmit={(v) => { setData({ ...data, typeIds: v.typeIds }); open(null); }} />;
  const save = () => send.mutate({ path: t ? `/templates/${t.id}` : '/templates', method: t ? 'PUT' : 'POST', body: { ...head, data } }, { onSuccess: () => navigate('/sablonlar') });
  const days = lengthOf(data);
  return (
    <Page title={head.name || 'Yeni şablon'} back="/sablonlar" action={t && !t.isDefault && <ConfirmButton className="btn small quiet" label="Şablonu sil" confirm="Sil" question="Şablon silinecek. Bu şablondan açılmış projeler etkilenmez." onConfirm={() => send.mutate({ path: `/templates/${t.id}`, method: 'DELETE' }, { onSuccess: () => navigate('/sablonlar', { replace: true }) })} />}>
      <Tabs value={tab} onChange={setTab} options={[['genel', 'Genel'], ['durumlar', 'Durumlar', data.statuses.length], ['isler', 'Hazır işler', tasks.length]]} />
      {tab === 'genel' && <div className="card form">
        <div className="cell field"><label htmlFor="n">Şablonun adı *</label><input id="n" value={head.name} maxLength={120} onChange={(e) => setHead({ ...head, name: e.target.value })} /></div>
        <div className="cell field"><label htmlFor="d">Açıklama</label><input id="d" value={head.description} maxLength={500} onChange={(e) => setHead({ ...head, description: e.target.value })} /></div>
        <div className="cell field"><span className="label">İş türleri</span><button type="button" className="picked" onClick={() => open('turler')}><span>{data.typeIds.length ? data.typeIds.map((x) => types.name(x)).join(', ') : 'Hepsi'}</span><b>Değiştir</b></button></div>
        <label className="check cell"><input type="checkbox" checked={head.isDefault} disabled={t?.isDefault} onChange={(e) => setHead({ ...head, isDefault: e.target.checked })} /><span>Varsayılan şablon<small>Yeni projede kendiliğinden seçili gelir.</small></span></label>
        <label className="check cell"><input type="checkbox" checked={head.active} onChange={(e) => setHead({ ...head, active: e.target.checked })} /><span>Aktif</span></label>
      </div>}
      {tab === 'durumlar' && <StatusLines value={data.statuses} onChange={(statuses) => setData({ ...data, statuses })} />}
      {tab === 'isler' && <Card title="Hazır işler" sub={tasks.length ? `Proje ${days} iş günü sürer` : 'Proje açılınca bu işler kendiliğinden oluşur'} action={<button className="btn small" onClick={() => open('is:yeni')}>İş ekle</button>}>
        {[...tasks].sort((a, b) => a.startDay - b.startDay).map((k) => <button type="button" className="row tpl-row" key={k.key} onClick={() => open(`is:${k.key}`)}>
          <span className="row-main"><span className="row-title">{k.title} {k.priority && ['HIGH', 'URGENT'].includes(k.priority) && <span className={`badge ${PRIORITY[k.priority][1]}`}>{PRIORITY[k.priority][0]}</span>}</span><span className="row-sub">{[k.role ?? 'Görevli belirtilmedi', k.effort && `${num(k.effort)} adam-gün`, k.after?.length && `önce: ${k.after.map((a) => tasks.find((x) => x.key === a)?.title).join(', ')}`].filter(Boolean).join('. ')}</span></span>
          <span className="tpl-bar" aria-hidden="true"><i style={{ left: `${(k.startDay / (days || 1)) * 100}%`, width: `${(k.days / (days || 1)) * 100}%` }} /></span><span className="tpl-days">{k.days === 1 ? `${k.startDay + 1}. gün` : `${k.startDay + 1}-${k.startDay + k.days}. gün`}</span></button>)}
        {!tasks.length && <p className="muted">İlk işi ekleyin.</p>}
      </Card>}
      <div className="dock"><button className="btn primary" disabled={!head.name.trim() || data.statuses.some((s) => !s.name.trim()) || send.isPending} onClick={save}>Şablonu kaydet</button></div>
    </Page>
  );
}

function StatusLines({ value, onChange }: { value: TemplateData['statuses']; onChange: (v: TemplateData['statuses']) => void }) {
  const set = (i: number, x: Partial<TemplateData['statuses'][number]>) => onChange(value.map((s, n) => (n === i ? { ...s, ...x } : s)));
  const up = (i: number) => { const n = [...value]; [n[i - 1], n[i]] = [n[i], n[i - 1]]; onChange(n); };
  return <Card title="Durumlar" sub="Panodaki sütunlar, soldan sağa">{value.map((s, i) => (
    <div className="status-line" key={i}>
      <input aria-label="Durum adı" value={s.name} onChange={(e) => set(i, { name: e.target.value })} />
      <Dropdown label="Anlamı" value={s.category} onChange={(v) => set(i, { category: v as Category })} options={[{ id: 'TODO', label: 'Bekliyor', tone: 'gray' }, { id: 'DOING', label: 'Sürüyor', tone: 'blue' }, { id: 'DONE', label: 'Bitti sayılır', tone: 'green' }]} />
      <button className="btn small" disabled={i === 0} onClick={() => up(i)}>Yukarı</button><button className="btn small quiet" disabled={value.length < 3} onClick={() => onChange(value.filter((_, n) => n !== i))}>Sil</button>
    </div>
  ))}<div className="actions"><button className="btn" disabled={value.length >= 12} onClick={() => onChange([...value.slice(0, -1), { name: 'Yeni durum', category: 'DOING' }, ...value.slice(-1)])}>Durum ekle</button></div></Card>;
}
