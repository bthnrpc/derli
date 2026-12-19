import { useState } from 'react';
import { Link, useParams } from 'react-router-dom';
import { useGet } from '../../api';
import { Bars, Chart, Legend, monthLabel, seriesColor } from '../../charts';
import { day, fold, num } from '../../format';
import { Card, Chips, type FieldSpec, FormPage, Loaded, Page, Row, Search } from '../../ui';
import type { Summary as ProjectSummary } from '../work/types';
import { CalendarTab, calendarPage } from './CalendarTab';
import { PlanEditor, type Ctx } from './Editor';
import { fromForm, PARAMS, toForm } from './params';
import { PastePage } from './PastePage';
import { when } from './TeamsTab';
import { type Line, Timeline } from './Timeline';
import { type DetailData, type DetailDto, type DetailResult, type DGroup, type DItem, type DPerson, type DStage, newKey, pct, type PersonDto, type WorkTeam } from './types';

type C = Ctx<DetailData, DetailResult>;

export function DetailPage() {
  const { id } = useParams();
  const q = useGet<DetailDto>(`/details/${id}`);
  const teams = useGet<WorkTeam[]>('/teams');
  const people = useGet<PersonDto[]>('/people');
  const plan = q.data?.id === Number(id) ? q.data : undefined;
  if (!plan || !teams.data || !people.data) return <Page title="Detaylı plan" back="/planlar"><Loaded q={q}>{() => null}</Loaded></Page>;
  const lists = { teams: teams.data, people: people.data };
  return (
    <PlanEditor<DetailData, DetailResult> key={`${plan.id}-${plan.version}`} plan={plan} base="/details" calculatePath={`/details/${id}/calculate`} suggestPath={`/details/${id}/suggest`} pathOf={(x) => `/planlar/detay/${x}`}
      kind={plan.parentId ? 'Detaylı plan senaryosu' : plan.source ? `Detaylı plan, ${plan.source.name} planından` : 'Detaylı plan'} itemName={(d, k) => d.items.find((i) => i.key === k)?.name} empty={(d) => d.items.length === 0}
      tabs={[['ozet', 'Özet'], ['isler', 'İşler'], ['dagilim', 'Takvim ve dağılım'], ['kisiler', 'Kişiler'], ['takvim', 'Çalışma günleri'], ['varsayim', 'Varsayımlar']]}
      subPage={(c) => itemPage(c) ?? personPage(c, lists) ?? calendarPage(c) ?? stagePage(c, lists.teams)} summary={(c) => <>{!plan.parentId && <ToProject planId={plan.id} />}<Summary c={c} source={plan.source} /></>}>
      {(tab, c) => tab === 'isler' ? <ItemsTab c={c} /> : tab === 'dagilim' ? <Schedule c={c} /> : tab === 'kisiler' ? <PeopleTab c={c} teams={lists.teams} /> : tab === 'takvim' ? <CalendarTab c={c} /> : <DefaultsTab c={c} teams={lists.teams} />}
    </PlanEditor>
  );
}

/** Plan beğenilince işlere dökülür; daha önce döküldüyse projeye götürür. */
function ToProject({ planId }: { planId: number }) {
  const projects = useGet<ProjectSummary[]>('/projects');
  if (!projects.data) return null;
  const p = projects.data.find((x) => x.project.planId === planId)?.project;
  return <Card><Row to={p ? `/projeler/${p.id}` : `/projeler/yeni?plan=${planId}`} title={p ? `Bu planla yürüyen proje: ${p.name}` : 'Plan hazırsa işlere dökün'} sub={p ? 'Plan değişirse projenin Özet sekmesinden güncelleyin' : 'Her paket, planda atanan kişiye iş olarak açılır; ilerlemeyi plana göre izlersiniz'} right="›" /></Card>;
}

function Summary({ c, source }: { c: C; source: DetailDto['source'] }) {
  const { data, result } = c;
  if (!result) return null;
  const effort = (g: string) => data.items.filter((i) => i.group === g).reduce((s, i) => s + Object.values(i.effort).reduce((a, b) => a + b, 0), 0);
  const point = (m: DetailResult['months'][number]) => ({ label: `${monthLabel(m.month)}${m.month.endsWith('-01') ? ` ${m.month.slice(2, 4)}` : ''}`, title: monthLabel(m.month, true) });
  return (
    <>
      <div className="grid two">
        <Card title="Hangi ay kaç kişi çalışıyor?" sub="Aylık ortalama, aşamalara göre"><Chart height={260} series={data.stages.map((s, i) => ({ key: s.key, name: s.name, color: seriesColor(i) }))} data={result.months.map((m) => ({ ...point(m), values: m.people }))} /></Card>
        <Card title="İşin ne kadarı bitmiş olacak?" sub="Plana göre ay sonu ilerlemesi"><Chart kind="area" max={1} height={290} format={(v) => `%${Math.round(v * 100)}`} series={[{ key: 'p', name: 'İlerleme', color: seriesColor(0) }]} data={result.months.map((m) => ({ ...point(m), values: { p: m.progress } }))} /></Card>
      </div>
      <div className="grid two">
        <Card title="Kişilerin doluluğu" sub="Plandaki günlerinin ne kadarında işi var"><Bars max={1} format={(v) => `%${Math.round(v * 100)}`} rows={[...result.people].sort((a, b) => b.busy - a.busy).map((p) => ({ key: p.key, label: data.people.find((x) => x.key === p.key)?.name, note: `${p.tasks} iş${p.overtimeHours ? `, ${num(p.overtimeHours)} saat mesai` : ''}`, value: p.busy, low: p.busy < 0.4 }))} /></Card>
        {source && <Card title="Kaba planla karşılaştırma" sub="Adam-gün, kaba plan ve detay">
          <Row title="Toplam" sub={`Kaba plan ${num(source.effort)}, bitiş ${day(source.finish)}`} right={<>{num(result.totalEffort)}<Diff now={result.totalEffort} was={source.effort} /></>} />
          {data.groups.filter((g) => source.effortByItem[g.key] != null).map((g) => <Row key={g.key} title={g.name} sub={`Kaba plan ${num(source.effortByItem[g.key])}`} right={effort(g.key) ? <>{num(effort(g.key))}<Diff now={effort(g.key)} was={source.effortByItem[g.key]} /></> : <small>Detay girilmedi</small>} />)}
        </Card>}
      </div>
    </>
  );
}
const Diff = ({ now, was }: { now: number; was: number }) => { const d = was ? Math.round(((now - was) / was) * 100) : 0; return <small className={d > 5 ? 'neg' : ''}>{d === 0 ? 'aynı' : `%${Math.abs(d)} ${d > 0 ? 'fazla' : 'az'}`}</small>; };

function Schedule({ c }: { c: C }) {
  const { data, result, open } = c;
  const [by, setBy] = useState<'is' | 'kisi'>('is');
  const [q, setQ] = useState('');
  if (!result?.start || !result.finish) return <div className="card hint">Takvimin çıkması için iş ve kişi girin.</div>;
  const color = (k: string) => seriesColor(data.stages.findIndex((s) => s.key === k));
  const stage = (k: string) => data.stages.find((s) => s.key === k)?.name ?? '';
  const person = (k: string) => data.people.find((p) => p.key === k)?.name ?? '';
  const group = (k: string | null) => data.groups.find((g) => g.key === k)?.name ?? null;
  const match = (s: string) => fold(s).includes(fold(q));
  const lines: Line[] = by === 'is'
    ? data.items.filter((i) => match(i.name)).map((i) => {
      const r = result.items.find((x) => x.key === i.key);
      return { key: i.key, name: i.name, sub: r ? `${day(r.start)} – ${day(r.finish)}` : 'Hesaplanamadı', group: group(i.group), onClick: () => open(`is:${i.key}`), bars: (r?.tasks ?? []).map((t) => ({ start: t.start, finish: t.finish, color: color(t.stage), text: t.people.map(person).join(', '), tip: `${i.name}, ${stage(t.stage)}` })) };
    })
    : data.people.filter((p) => match(p.name)).map((p) => {
      const load = result.people.find((x) => x.key === p.key);
      return { key: p.key, name: p.name, sub: load && `%${Math.round(load.busy * 100)} dolu, ${load.tasks} iş`, onClick: () => open(`kisi:${p.key}`), bars: result.items.flatMap((i) => i.tasks.filter((t) => t.people.includes(p.key)).map((t) => ({ start: t.start, finish: t.finish, color: color(t.stage), text: data.items.find((x) => x.key === i.key)?.name ?? '', tip: stage(t.stage) }))).sort((a, b) => (a.start < b.start ? -1 : 1)) };
    });
  return (
    <>
      <div className="toolbar"><Chips value={by} onChange={setBy} options={[['is', 'İşe göre'], ['kisi', 'Kişiye göre']]} /><Search value={q} onChange={setQ} placeholder={by === 'is' ? 'İş ara' : 'Kişi ara'} /></div>
      <Timeline start={result.start} finish={result.finish} lines={lines} toolbar={<Legend series={data.stages.map((s, i) => ({ key: s.key, name: s.name, color: seriesColor(i) }))} />} />
    </>
  );
}

function ItemsTab({ c }: { c: C }) {
  const { data, result, open } = c;
  const [q, setQ] = useState('');
  const person = (k: string) => data.people.find((p) => p.key === k)?.name ?? '';
  const rows = data.items.filter((i) => fold(i.name).includes(fold(q)));
  const table = (items: DItem[]) => (
    <div className="table-card"><table>
      <thead><tr><th>İş paketi</th>{data.stages.map((s) => <th key={s.key} className="num phone-off">{s.name}</th>)}<th className="phone-off">Kimler</th><th className="phone-off">Başlangıç</th><th>Bitiş</th></tr></thead>
      <tbody>{items.map((i) => {
        const r = result?.items.find((x) => x.key === i.key);
        return <tr key={i.key} className="link" onClick={() => open(`is:${i.key}`)}><td><button className="link-btn">{i.name}</button></td>{data.stages.map((s) => <td key={s.key} className="num phone-off">{i.effort[s.key] ? num(i.effort[s.key]) : '–'}</td>)}<td className="phone-off">{r ? [...new Set(r.tasks.flatMap((t) => t.people))].map(person).join(', ') : '–'}</td><td className="phone-off">{r ? day(r.start) : '–'}</td><td>{r ? day(r.finish) : <span className="neg">Hesaplanamadı</span>}</td></tr>;
      })}</tbody></table></div>
  );
  return (
    <>
      <div className="actions no-print"><button className="btn primary" onClick={() => open('is:yeni')}>İş paketi ekle</button><button className="btn" onClick={() => open('yapistir')}>Excel'den yapıştır</button><button className="btn" onClick={() => open('faz:yeni')}>Faz ekle</button></div>
      {data.items.length > 10 && <Search value={q} onChange={setQ} placeholder="İş ara" />}
      {data.groups.map((g) => {
        const mine = rows.filter((i) => i.group === g.key);
        return <Card key={g.key} title={g.name} sub={g.after.length ? `${g.after.map((k) => data.groups.find((x) => x.key === k)?.name).join(', ')} bitince başlar` : `${mine.length} paket`} action={<button className="btn small quiet" onClick={() => open(`faz:${g.key}`)}>Faz ayarı</button>}>{mine.length ? table(mine) : <p className="muted">Bu fazda henüz paket yok.</p>}</Card>;
      })}
      {rows.some((i) => !data.groups.some((g) => g.key === i.group)) && <Card title={data.groups.length ? 'Fazsız işler' : 'İş paketleri'}>{table(rows.filter((i) => !data.groups.some((g) => g.key === i.group)))}</Card>}
    </>
  );
}

function itemPage(c: C) {
  const { data, result, change, sub, open } = c;
  const close = () => open(null);
  if (sub === 'yapistir')
    return <PastePage stages={data.stages} count={data.items.length} onClose={close} onSave={(rows, replace) => {
      const groups: DGroup[] = [...data.groups];
      const keyOf = (name: string | null) => {
        if (!name) return null;
        let g = groups.find((x) => fold(x.name) === fold(name));
        if (!g) groups.push((g = { key: newKey(), name, after: [] }));
        return g.key;
      };
      const items: DItem[] = rows.map((r) => ({ key: newKey(), group: keyOf(r.group), name: r.name, notBefore: null, after: [], people: [], effort: r.effort }));
      change({ ...data, groups, items: replace ? items : [...data.items, ...items] });
      close();
    }} />;
  if (sub?.startsWith('faz:')) {
    const g = data.groups.find((x) => x.key === sub.slice(4));
    const key = g?.key ?? newKey();
    return <FormPage title={g ? g.name : 'Yeni faz'} submit="Tamam" onClose={close} initial={g ?? {}} fields={[{ name: 'name', label: 'Fazın adı', required: true }, { name: 'after', label: 'Hangi fazlar bitmeden başlayamaz?', type: 'multi', pick: data.groups.filter((x) => x !== g).map((x) => ({ id: x.key, label: x.name })) }]}
      extra={g && <div className="actions"><button type="button" className="btn danger" onClick={() => { change({ ...data, groups: data.groups.filter((x) => x !== g).map((x) => ({ ...x, after: x.after.filter((k) => k !== g.key) })), items: data.items.map((i) => (i.group === g.key ? { ...i, group: null } : i)) }); close(); }}>Fazı sil, işler kalsın</button></div>}
      onSubmit={(v) => { const next = { key, name: v.name, after: v.after }; change({ ...data, groups: g ? data.groups.map((x) => (x === g ? next : x)) : [...data.groups, next] }); close(); }} />;
  }
  if (!sub?.startsWith('is:')) return null;
  const item: DItem = data.items.find((i) => i.key === sub.slice(3)) ?? { key: newKey(), group: data.items.at(-1)?.group ?? data.groups[0]?.key ?? null, name: '', notBefore: null, after: [], people: [], effort: {} };
  const exists = data.items.includes(item);
  const r = result?.items.find((x) => x.key === item.key);
  const fields: FieldSpec[] = [
    { name: 'name', label: 'İş paketinin adı', required: true }, { name: 'group', label: 'Faz', type: 'select', options: [{ value: '', label: 'Yok' }, ...data.groups.map((g) => ({ value: g.key, label: g.name }))] },
    ...data.stages.map((s, i): FieldSpec => ({ name: `e_${s.key}`, label: s.name, type: 'number', half: true, section: i === 0 ? 'Kaç adam-günlük iş?' : undefined })),
    { name: 'after', label: 'Hangi işler bitmeden başlayamaz?', type: 'multi', section: 'Sıra ve kişi', pick: data.items.filter((i) => i !== item).map((i) => ({ id: i.key, label: i.name })) }, { name: 'notBefore', label: 'Şu tarihten önce başlamasın', type: 'date' },
    { name: 'people', label: 'Yalnızca şu kişiler yapsın', type: 'multi', hint: 'Boş bırakırsanız program seçer.', pick: data.people.map((p) => ({ id: p.key, label: p.name })) },
  ];
  return <FormPage title={exists ? item.name : 'Yeni iş paketi'} sub={r && r.tasks.map((t) => `${data.stages.find((s) => s.key === t.stage)?.name}: ${t.people.map((k) => data.people.find((p) => p.key === k)?.name).join(', ')} (${day(t.start)} – ${day(t.finish)})`).join('. ')} submit="Tamam" onClose={close} fields={fields}
    initial={{ ...item, ...Object.fromEntries(data.stages.map((s) => [`e_${s.key}`, item.effort[s.key]])) }}
    extra={exists && <div className="actions"><button type="button" className="btn danger" onClick={() => { change({ ...data, items: data.items.filter((i) => i !== item).map((i) => ({ ...i, after: i.after.filter((k) => k !== item.key) })) }); close(); }}>İşi sil</button></div>}
    onSubmit={(v) => {
      const next: DItem = { key: item.key, name: v.name, group: v.group, notBefore: v.notBefore, after: v.after, people: v.people, effort: Object.fromEntries(data.stages.map((s) => [s.key, v[`e_${s.key}`] ?? 0]).filter(([, x]) => x > 0)) };
      change({ ...data, items: exists ? data.items.map((x) => (x === item ? next : x)) : [...data.items, next] });
      close();
    }} />;
}

const skillText = (p: { skills: { teamId: number; power: number }[] }, teams: WorkTeam[]) => p.skills.map((s) => `${teams.find((t) => t.id === s.teamId)?.name} (${num(s.power)})`).join(', ') || 'Ekibi yok';

function PeopleTab({ c, teams }: { c: C; teams: WorkTeam[] }) {
  const { data, result, open } = c;
  return (
    <>
      <div className="actions"><button className="btn primary" onClick={() => open('kisi-sec')}>Listeden kişi ekle</button><button className="btn" onClick={() => open('kisi:yeni')}>Denemek için kişi ekle</button></div>
      <Card title={`${data.people.length} kişi`} sub="İşleri bu kişilere program dağıtır; herkes yalnızca kendi ekibinin işini alır">
        {data.people.map((p) => { const l = result?.people.find((x) => x.key === p.key); const last = p.periods[p.periods.length - 1]; return <Row key={p.key} onClick={() => open(`kisi:${p.key}`)} title={<>{p.name} {!p.personId && <span className="badge amber">Deneme</span>}</>} sub={`${skillText(p, teams)}. Zamanının %${pct(last.allocation)}'i, ${p.periods.length > 1 ? `${p.periods.length} dönem` : when(last).toLowerCase()}`} right={l && <><span className={l.busy < 0.4 ? 'neg' : ''}>%{Math.round(l.busy * 100)}</span><small>{l.tasks} iş</small></>} />; })}
        {!data.people.length && <p className="muted">Henüz kişi yok. Önce <Link to="/calisanlar"><u>Çalışanlar</u></Link> sayfasından ekibinizi girin.</p>}
      </Card>
    </>
  );
}

const periodFields: FieldSpec[] = [
  { name: 'allocation', label: 'Zamanının yüzde kaçı bu planda?', type: 'number', required: true, half: true }, { name: 'factor', label: 'Gücünün yüzde kaçıyla çalışır?', type: 'number', required: true, half: true, hint: 'Yeni gelen için ilk haftalarda 50 gibi' },
  { name: 'from', label: 'Başlangıç', type: 'date', half: true, hint: 'Boşsa baştan beri' }, { name: 'to', label: 'Ayrılış', type: 'date', half: true, hint: 'Boşsa sonuna kadar' },
];
const readPeriod = (v: Record<string, any>) => ({ from: v.from, to: v.to, factor: v.factor / 100, allocation: v.allocation / 100 });

function personPage(c: C, lists: { teams: WorkTeam[]; people: PersonDto[] }) {
  const { data, change, sub, open } = c;
  const close = () => open(null);
  if (sub === 'kisi-sec') {
    const left = lists.people.filter((p) => p.active && !data.people.some((x) => x.personId === p.id));
    return <FormPage title="Listeden kişi ekle" submit="Ekle" onClose={close} fields={[{ name: 'ids', label: 'Kimler çalışacak?', type: 'multi', pick: left.map((p) => ({ id: p.id, label: `${p.name}, ${skillText(p, lists.teams)}` })) }]}
      extra={!left.length && <p className="muted">Listedeki herkes zaten planda.</p>}
      onSubmit={(v) => { change({ ...data, people: [...data.people, ...left.filter((p) => v.ids.includes(p.id)).map((p): DPerson => ({ key: `p${p.id}`, personId: p.id, name: p.name, skills: p.skills, leaves: p.leaves, annualLeaveDays: p.annualLeaveDays, periods: [{ from: null, to: null, factor: 1, allocation: 1 }] }))] }); close(); }} />;
  }
  if (!sub?.startsWith('kisi:')) return null;
  const [, key, part] = sub.split(':');
  const p = data.people.find((x) => x.key === key);
  const save = (x: DPerson) => change({ ...data, people: p ? data.people.map((y) => (y === p ? x : y)) : [...data.people, x] });
  if (!p || part === 'bilgi')
    return <FormPage title={p ? p.name : 'Denemek için kişi ekle'} sub="Yalnızca bu planda görünür, ortak listeye eklenmez" submit="Tamam" onClose={close}
      initial={p ? { ...p, ...Object.fromEntries(p.skills.map((s) => [`t${s.teamId}`, s.power])) } : { name: 'Yeni kişi', annualLeaveDays: 14 }}
      fields={[{ name: 'name', label: 'Ad', required: true }, { name: 'annualLeaveDays', label: 'Yılda kaç gün izinli?', type: 'int', required: true }, ...lists.teams.map((t, i): FieldSpec => ({ name: `t${t.id}`, label: t.name, type: 'number', half: true, hint: i === 0 ? '1 = standart kişi. Yapmıyorsa boş bırakın.' : undefined, section: i === 0 ? 'Hangi ekipte, ne kadar güçlü?' : undefined }))]}
      onSubmit={(v) => { save({ key: p?.key ?? newKey(), personId: null, name: v.name, annualLeaveDays: v.annualLeaveDays, leaves: p?.leaves ?? [], periods: p?.periods ?? [{ from: null, to: null, factor: 1, allocation: 1 }], skills: lists.teams.filter((t) => v[`t${t.id}`] > 0).map((t) => ({ teamId: t.id, power: v[`t${t.id}`] })) }); close(); }} />;
  if (part) {
    const i = Number(part);
    const x = p.periods[i];
    return <FormPage title={x ? 'Dönemi düzenle' : 'Yeni dönem'} sub={p.name} submit="Tamam" onClose={close} fields={periodFields} initial={x ? { ...x, allocation: pct(x.allocation), factor: pct(x.factor) } : { allocation: 100, factor: 100 }} onSubmit={(v) => { save({ ...p, periods: x ? p.periods.map((y, j) => (j === i ? readPeriod(v) : y)) : [...p.periods, readPeriod(v)] }); close(); }} />;
  }
  return (
    <Page title={p.name} sub={skillText(p, lists.teams)} onBack={close} narrow action={!p.personId && <button className="btn small" onClick={() => open(`kisi:${p.key}:bilgi`)}>Düzenle</button>}>
      <Card title="Bu planda çalıştığı dönemler" action={<button className="btn small" onClick={() => open(`kisi:${p.key}:${p.periods.length}`)}>Dönem ekle</button>}>
        {p.periods.map((x, i) => <Row key={i} onClick={() => open(`kisi:${p.key}:${i}`)} title={when(x)} sub={`Zamanının %${pct(x.allocation)}'i, gücünün %${pct(x.factor)}'i`} right="›" />)}
        {p.periods.length > 1 && <p><button className="btn small" onClick={() => save({ ...p, periods: p.periods.slice(0, -1) })}>Son dönemi sil</button></p>}
      </Card>
      <Card title="İzin">{p.leaves.map((l, i) => <Row key={i} title={`${day(l.from)} – ${day(l.to)}`} />)}<p className="muted">Yılda {p.annualLeaveDays} gün izin hesaba katılıyor.{p.personId && <> İzin, ekip ve güç bilgisi <Link to={`/calisanlar/${p.personId}`}><u>çalışan kartından</u></Link> gelir.</>}</p></Card>
      <div className="actions"><button className="btn danger" onClick={() => { change({ ...data, people: data.people.filter((x) => x !== p), items: data.items.map((i) => ({ ...i, people: i.people.filter((k) => k !== p.key) })) }); close(); }}>Plandan çıkar</button></div>
    </Page>
  );
}

function DefaultsTab({ c, teams }: { c: C; teams: WorkTeam[] }) {
  const { data, open } = c;
  return (
    <>
      <Card title="Dağıtım" action={<button className="btn small" onClick={() => open('genel')}>Değiştir</button>}>
        <Row title="Plan başlangıcı" right={day(data.start)} /><Row title="İşler hangi sırayla dağıtılsın?" right={data.priority === 'ORDER' ? 'Listedeki sırayla' : 'Arkası uzun olan önce'} /><Row title="Bir işte aynı anda en fazla" right={`${data.maxCrew} kişi`} />
      </Card>
      <div className="grid two">{data.stages.map((s) => (
        <Card key={s.key} title={s.name} sub={s.after.length ? `${s.after.map((k) => data.stages.find((x) => x.key === k)?.name).join(' ve ')} bitince` : 'İlk aşama'} action={<button className="btn small" onClick={() => open(`asama:${s.key}`)}>Değiştir</button>}>
          <Row title="Bu işi hangi ekip yapar?" right={teams.find((t) => t.id === s.teamId)?.name ?? <span className="neg">Seçilmedi</span>} />
          {!!s.params.overlap && <Row title="Önceki aşamayla birlikte yürüyebilen" right={`%${num(pct(s.params.overlap)!)}`} />}
          {!!s.params.risk && <Row title="Risk payı" right={`%${num(pct(s.params.risk)!)}`} />}
        </Card>
      ))}</div>
      <div className="actions"><button className="btn" onClick={() => open('asama:yeni')}>Aşama ekle</button></div>
    </>
  );
}

function stagePage(c: C, teams: WorkTeam[]) {
  const { data, change, sub, open } = c;
  const close = () => open(null);
  if (sub === 'genel')
    return <FormPage title="Dağıtım kuralları" submit="Tamam" onClose={close} initial={data} fields={[{ name: 'start', label: 'Plan başlangıcı', type: 'date', required: true }, { name: 'priority', label: 'İşler hangi sırayla dağıtılsın?', type: 'select', options: [{ value: 'ORDER', label: 'Listedeki sırayla' }, { value: 'LONGEST', label: 'Arkasında en çok iş bekleyen önce' }] }, { name: 'maxCrew', label: 'Bir işte aynı anda en fazla kaç kişi çalışsın?', type: 'int', required: true }]}
      onSubmit={(v) => { change({ ...data, start: v.start, priority: v.priority, maxCrew: v.maxCrew }); close(); }} />;
  if (!sub?.startsWith('asama:')) return null;
  const stage = data.stages.find((s) => s.key === sub.slice(6));
  const before = stage ? data.stages.slice(0, data.stages.indexOf(stage)) : data.stages;
  return <FormPage title={stage ? stage.name : 'Yeni aşama'} submit="Tamam" onClose={close}
    fields={[{ name: 'name', label: 'Aşamanın adı', required: true }, { name: 'teamId', label: 'Bu işi hangi ekip yapar?', type: 'select', options: [{ value: '', label: 'Seçin' }, ...teams.map((t) => ({ value: String(t.id), label: t.name }))], hint: 'Yalnızca bu ekipteki kişilere dağıtılır.' }, { name: 'after', label: 'Hangi aşamalardan sonra gelir?', type: 'multi', pick: before.map((s) => ({ id: s.key, label: s.name })) }, ...PARAMS.map(([k, label, hint, chained]): FieldSpec => ({ name: k, label, hint, type: 'number', required: true, show: (v) => !chained || v.after.length > 0 }))]}
    initial={stage ? { ...stage, ...toForm(stage.params) } : { after: data.stages.length ? [data.stages[data.stages.length - 1].key] : [], decay: 70, risk: 0, overlap: 0, drag: 0 }}
    extra={stage && data.stages.length > 1 && !data.items.some((i) => i.effort[stage.key]) && <div className="actions"><button type="button" className="btn danger" onClick={() => { change({ ...data, stages: data.stages.filter((s) => s !== stage).map((s) => ({ ...s, after: s.after.filter((a) => a !== stage.key) })) }); close(); }}>Aşamayı sil</button></div>}
    onSubmit={(v) => {
      const p = fromForm(v);
      const next: DStage = { key: stage?.key ?? newKey(), name: v.name, teamId: v.teamId ? Number(v.teamId) : null, after: v.after, params: { ...p, overlap: p.overlap ?? 0, drag: p.drag ?? 0 } };
      change({ ...data, stages: stage ? data.stages.map((s) => (s === stage ? next : s)) : [...data.stages, next] });
      close();
    }} />;
}
