import { useState } from 'react';
import { FilterBox } from '../../filter';
import { Link, useNavigate, useSearchParams } from 'react-router-dom';
import { type Me, type Option, useGet, useSend } from '../../api';
import { day, fold, num, today } from '../../format';
import { type FieldSpec, FormPage, Loaded, Page, rememberList } from '../../ui';
import type { PlanRow } from '../plan/types';
import { rolesOf, type Template } from './Templates';
import type { Project, Summary } from './types';

export const Slip = ({ s }: { s: Summary }) => {
  const d = s.progress.slipDays;
  if (s.project.status === 'DONE') return <span className="badge green">Tamamlandı</span>;
  if (d == null && s.project.startOn && s.project.startOn > today() && s.progress.actual === 0) return <span className="badge gray">Başlamadı</span>;
  if (d == null) return s.overdue ? <span className="badge red">{s.overdue} geciken iş</span> : null;
  return d > 0 ? <span className="badge red">{d} gün geride</span> : <span className="badge green">{d < 0 ? `${-d} gün önde` : 'Planında'}</span>;
};
export const ProgressBar = ({ s }: { s: Summary }) => (
  <div className="progress" role="img" aria-label={`Biten yüzde ${Math.round(s.progress.actual * 100)}${s.progress.planned != null ? `, planlanan yüzde ${Math.round(s.progress.planned * 100)}` : ''}`}>
    <i style={{ width: `${s.progress.actual * 100}%` }} />{s.progress.planned != null && <u style={{ left: `${s.progress.planned * 100}%` }} />}
  </div>
);

export function Projects({ me }: { me: Me }) {
  const list = useGet<Summary[]>('/projects');
  const [q, setQ] = useState('');
  const [f, setF] = useState<'PROJECT' | 'MAINTENANCE' | 'DONE' | 'ALL'>('PROJECT');
  const manager = me.role === 'ADMIN' || me.role === 'OFFICE';
  const base = (list.data ?? []).filter((s) => fold(`${s.project.key} ${s.project.name} ${s.project.customerTitle ?? ''}`).includes(fold(q)));
  const test = { PROJECT: (s: Summary) => s.project.status === 'ACTIVE' && s.project.kind === 'PROJECT', MAINTENANCE: (s: Summary) => s.project.status === 'ACTIVE' && s.project.kind === 'MAINTENANCE', DONE: (s: Summary) => s.project.status === 'DONE', ALL: () => true };
  const rows = base.filter(test[f]);
  return (
    <Page title="Projeler" action={manager && <Link className="btn primary small" to="/projeler/yeni">Yeni proje</Link>}>
      <FilterBox q={q} onQ={setQ} placeholder="Proje, müşteri ara" groups={[{ label: 'Durum', value: f, onChange: setF, base: 'ALL', options: [['PROJECT', 'Süren', base.filter(test.PROJECT).length], ['MAINTENANCE', 'Bakımda', base.filter(test.MAINTENANCE).length], ['DONE', 'Biten', base.filter(test.DONE).length], ['ALL', 'Hepsi', base.length]] }]} />
      <Loaded q={list}>{() => rows.length ? <div className="tiles" onClickCapture={() => rememberList(rows.map((s) => `/projeler/${s.project.id}`))}>{rows.map((s) => (
        <Link key={s.project.id} to={`/projeler/${s.project.id}`} className="card tile">
          <div className="tile-head"><span className="code">{s.project.key}</span><Slip s={s} /></div>
          <h2>{s.project.name}</h2><p className="muted">{s.project.customerTitle ?? 'İç proje'}{s.project.dueOn && `, hedef ${day(s.project.dueOn)}`}</p>
          <ProgressBar s={s} /><p><b>%{Math.round(s.progress.actual * 100)}</b> <span className="muted">bitti{s.progress.planned != null && `, planda %${Math.round(s.progress.planned * 100)}`}. {num(s.open)} açık iş</span></p>
        </Link>
      ))}</div> : <div className="card hint">{manager ? <><p>Bu listede proje yok. Boş bir proje açabilir veya detaylı bir planı işlere dökebilirsiniz.</p><Link className="btn" to="/planlar">Planlara git</Link></> : 'Üyesi olduğunuz proje yok.'}</div>}</Loaded>
    </Page>
  );
}

/** "Örnek E-ticaret Uygulaması" → OEU; kullanıcı değiştirebilir. */
const keyOf = (name: string) => fold(name).replace(/[^a-z0-9 ]/g, '').split(/\s+/).filter(Boolean).map((w) => w[0]).join('').toUpperCase().replace(/^[0-9]+/, '').slice(0, 5);

export function projectFields(customers: Option[], users: Option[], p?: Project): FieldSpec[] {
  return [
    { name: 'name', label: 'Proje adı', required: true, half: !p }, ...(p ? [] : [{ name: 'key', label: 'Kısa kod', required: true, half: true, hint: 'İş numaralarının başına gelir, sonra değişmez. Örn. WEB-12' }]),
    { name: 'customerId', label: 'Müşteri', type: 'pick', pick: customers }, { name: 'startOn', label: 'Başlangıç', type: 'date', half: true }, { name: 'dueOn', label: 'Hedef bitiş', type: 'date', half: true },
    { name: 'memberIds', label: 'Kimler görebilsin?', type: 'multi', pick: users, hint: 'Yönetici ve ofis her projeyi görür.' }, { name: 'description', label: 'Açıklama', type: 'area' },
  ];
}

export function NewProject() {
  const navigate = useNavigate();
  const [params] = useSearchParams();
  const planId = Number(params.get('plan')) || null;
  const customers = useGet<Option[]>('/lookup/customers');
  const users = useGet<Option[]>('/lookup/technicians');
  const plans = useGet<PlanRow[]>('/plans', !!planId);
  const templates = useGet<Template[]>('/templates');
  const [chosen, setChosen] = useState<number | null>(Number(params.get('sablon')) || null);
  const send = useSend<{ id: number; plan: { created: number; withoutUser: number } | null }>(planId ? 'Plan işlere döküldü' : 'Proje açıldı');
  const plan = plans.data?.find((p) => p.id === planId);
  if (!customers.data || !users.data || !templates.data || (planId && !plans.data)) return null;
  const usable = templates.data.filter((x) => x.active);
  const template = usable.find((x) => x.id === chosen) ?? null;
  if (!template && !plan) return (
    <Page title="Hangi şablonla?" sub="İşler, durumlar ve sıralama hazır gelir" back="/projeler" action={<Link className="btn small" to="/sablonlar">Şablonları düzenle</Link>}>
      <div className="tiles">{usable.map((x) => <button key={x.id} className="card tile" onClick={() => setChosen(x.id)}><h2>{x.name}</h2><p className="muted">{x.description}</p><p>{x.data.tasks.length ? <><b>{x.data.tasks.length} hazır iş</b>: {x.data.tasks.slice(0, 4).map((k) => k.title).join(', ')}{x.data.tasks.length > 4 && '…'}</> : 'Boş başlar'}</p></button>)}</div>
    </Page>
  );
  const roles = template ? rolesOf(template) : [];
  return <FormPage title={plan ? 'Planı işlere dök' : 'Yeni proje'} sub={plan ? `${plan.name}: her paket bir iş, her aşama alt iş olur` : `${template!.name}${template!.data.tasks.length ? `, ${template!.data.tasks.length} iş açılacak` : ''}`} submit={plan ? 'İşleri oluştur' : 'Projeyi aç'} busy={send.isPending} onClose={() => navigate(-1)}
    initial={{ name: plan?.name.replace(/ \(detay\)$/, ''), key: plan ? keyOf(plan.name) : '', startOn: today() }} fields={plan ? projectFields(customers.data, users.data).filter((f) => f.name !== 'startOn' && f.name !== 'dueOn') : [...projectFields(customers.data, users.data).filter((f) => f.name !== 'dueOn'), ...roles.map((r, i): FieldSpec => ({ name: `rol${i}`, label: r, type: 'select', half: true, section: i === 0 ? 'Kim ne yapacak?' : undefined, hint: `${template!.data.tasks.filter((k) => k.role === r).length} iş`, options: [{ value: '', label: 'Sonra seçilecek' }, ...users.data!.map((u) => ({ value: String(u.id), label: u.label }))] }))]}
    onSubmit={(v) => send.mutate({ path: '/projects', body: { ...v, planId, templateId: template?.id ?? null, assign: Object.fromEntries(roles.map((r, i) => [r, v[`rol${i}`]]).filter(([, u]) => u).map(([r, u]) => [r, Number(u)])) } }, { onSuccess: (r) => navigate(`/projeler/${r.id}`, { replace: true }) })} />;
}
