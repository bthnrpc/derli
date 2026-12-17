import { useNavigate, useParams } from 'react-router-dom';
import { useGet, useSend } from '../../api';
import { Bars, Legend, seriesColor } from '../../charts';
import { day, num } from '../../format';
import { Card, type FieldSpec, FormPage, Loaded, Page, Row } from '../../ui';
import { CalendarTab, calendarPage } from './CalendarTab';
import { PlanEditor, type Ctx } from './Editor';
import { fromForm, PARAMS, paramsFor, toForm } from './params';
import { PastePage } from './PastePage';
import { memberPage, TeamsTab } from './TeamsTab';
import { Timeline } from './Timeline';
import { type Item, newKey, pct, type PlanData, type PlanDto, type PlanResult, type Stage, teamPower } from './types';

type C = Ctx<PlanData, PlanResult>;

export function PlanPage() {
  const { id } = useParams();
  const navigate = useNavigate();
  const q = useGet<PlanDto>(`/plans/${id}`);
  const send = useSend<{ id: number }>();
  const plan = q.data?.id === Number(id) ? q.data : undefined;
  if (!plan) return <Page title="Plan" back="/planlar"><Loaded q={q}>{() => null}</Loaded></Page>;
  return (
    // Kaydedilince sürüm artar ve editör kayıtlı halden yeniden başlar
    <PlanEditor<PlanData, PlanResult> key={`${plan.id}-${plan.version}`} plan={plan} base="/plans" calculatePath="/plans/calculate" suggestPath="/plans/suggest" pathOf={(x) => `/planlar/${x}`} kind={plan.parentId ? 'Kaba plan senaryosu' : 'Kaba plan'}
      itemName={(d, k) => d.items.find((i) => i.key === k)?.name} empty={(d) => d.items.length === 0}
      tabs={[['ozet', 'Özet'], ['isler', 'İşler'], ['ekip', 'Ekip'], ['takvim', 'Çalışma günleri'], ['varsayim', 'Varsayımlar']]}
      actions={(dirty) => <button className="btn small" disabled={dirty || send.isPending || !plan.data.items.length} title={dirty ? 'Önce kaydedin' : undefined} onClick={() => send.mutate({ path: '/details', body: { name: `${plan.name} (detay)`, sourceId: plan.id } }, { onSuccess: (p) => navigate(`/planlar/detay/${p.id}`) })}>Detaylı plan çıkar</button>}
      subPage={(c) => itemPage(c) ?? memberPage(c) ?? calendarPage(c) ?? stagePage(c)}
      summary={(c) => <><PlanTimeline c={c} /><Card title="Ekip doluluğu" sub="Plan boyunca çalışılan günlerin oranı"><Bars max={1} format={(v) => `%${Math.round(v * 100)}`} rows={(c.result?.members ?? []).map((m) => {
        const t = c.data.teams.find((x) => x.key === m.team);
        const p = t?.members.find((x) => x.key === m.member);
        return { key: m.team + m.member, label: p?.name, note: t?.name, value: m.busy, low: m.busy < 0.4 };
      })} /></Card></>}>
      {(tab, c) => tab === 'isler' ? <ItemsTab c={c} /> : tab === 'ekip' ? <TeamsTab c={c} /> : tab === 'takvim' ? <CalendarTab c={c} /> : <DefaultsTab c={c} />}
    </PlanEditor>
  );
}

function PlanTimeline({ c }: { c: C }) {
  const { data, result, open } = c;
  if (!result?.start || !result.finish) return null;
  const idx = (k: string) => data.stages.findIndex((s) => s.key === k);
  return <Timeline start={result.start} finish={result.finish} toolbar={<Legend series={data.stages.map((s, i) => ({ key: s.key, name: s.name, color: seriesColor(i) }))} />}
    lines={data.items.map((i) => {
      const r = result.items.find((x) => x.key === i.key);
      return { key: i.key, name: i.name, sub: r ? `${num(Math.ceil(r.days))} iş günü` : 'Hesaplanamadı', group: i.group, onClick: () => open(`is:${i.key}`),
        bars: (r?.stages ?? []).map((s) => ({ start: s.start, finish: s.finish, color: seriesColor(idx(s.stage)), text: data.stages[idx(s.stage)].name, tip: `${i.name}, ${num(i.effort[s.stage])} adam-gün` })) };
    })} />;
}

function ItemsTab({ c }: { c: C }) {
  const { data, result, open } = c;
  return (
    <>
      <div className="actions no-print"><button className="btn primary" onClick={() => open('is:yeni')}>İş ekle</button><button className="btn" onClick={() => open('yapistir')}>Excel'den yapıştır</button></div>
      {data.items.length === 0 ? <div className="card hint">Planlanacak işleri ekleyin ya da Excel'den toplu yapıştırın.</div> : (
        <section className="card table-card"><table>
          <thead><tr><th>İş</th><th className="phone-off">Ekip</th>{data.stages.map((s) => <th key={s.key} className="num phone-off">{s.name}</th>)}<th className="phone-off">Başlangıç</th><th>Bitiş</th></tr></thead>
          <tbody>{data.items.map((i) => {
            const r = result?.items.find((x) => x.key === i.key);
            return <tr key={i.key} className="link" onClick={() => open(`is:${i.key}`)}><td><button className="link-btn" onClick={() => open(`is:${i.key}`)}>{i.name}</button>{i.group && <small>{i.group}</small>}</td><td className="phone-off">{data.teams.find((t) => t.key === i.team)?.name ?? <span className="neg">Seçilmedi</span>}</td>{data.stages.map((s) => <td key={s.key} className="num phone-off">{i.effort[s.key] ? num(i.effort[s.key]) : '–'}</td>)}<td className="phone-off">{r ? day(r.start) : '–'}</td><td>{r ? day(r.finish) : <span className="neg">Hesaplanamadı</span>}</td></tr>;
          })}</tbody></table></section>
      )}
    </>
  );
}

function itemPage(c: C) {
  const { data, result, change, sub, open } = c;
  const close = () => open(null);
  if (sub === 'yapistir')
    return <PastePage stages={data.stages} count={data.items.length} onClose={close} teams={data.teams} onSave={(rows, replace, team) => {
      const items: Item[] = rows.map((r) => ({ key: newKey(), group: r.group, name: r.name, team, notBefore: null, after: [], overrides: {}, effort: r.effort }));
      change({ ...data, items: replace ? items : [...data.items, ...items] });
      close();
    }} />;
  if (!sub?.startsWith('is:')) return null;
  const index = data.items.findIndex((i) => i.key === sub.slice(3));
  const item: Item = data.items[index] ?? { key: newKey(), group: data.items.at(-1)?.group ?? null, name: '', team: data.teams[0]?.key ?? null, notBefore: null, after: [], effort: {}, overrides: {} };
  const exists = index >= 0;
  const r = result?.items.find((x) => x.key === item.key);
  const custom = Object.keys(item.overrides).length > 0;
  const fields: FieldSpec[] = [
    { name: 'name', label: 'İşin adı', required: true }, { name: 'team', label: 'Ekip', type: 'select', half: true, options: data.teams.map((t) => ({ value: t.key, label: t.name })) }, { name: 'group', label: 'Faz veya grup', half: true },
    ...data.stages.map((s, i): FieldSpec => ({ name: `e_${s.key}`, label: `${s.name}`, type: 'number', half: true, section: i === 0 ? 'Kaç adam-günlük iş?' : undefined })),
    { name: 'after', label: 'Hangi işler bitmeden başlayamaz?', type: 'multi', section: 'Sıra', pick: data.items.filter((i) => i.key !== item.key).map((i) => ({ id: i.key, label: i.name })) }, { name: 'notBefore', label: 'Şu tarihten önce başlamasın', type: 'date' },
    { name: 'custom', label: 'Bu işe özel varsayım gir', type: 'check', hint: 'Geçiş, risk ve katkı oranları bu işte farklıysa', section: 'Varsayımlar' },
    ...data.stages.flatMap((s) => paramsFor(s.after).map(([k, label]): FieldSpec => ({ name: `${s.key}_${k}`, label: `${s.name}: ${label}`, type: 'number', show: (v) => v.custom, hint: `Boş bırakılırsa genel değer: ${num(pct(s.params[k]) ?? 0)}` }))),
  ];
  const put = (items: Item[]) => { change({ ...data, items }); close(); };
  const swap = (d: number) => { const n = [...data.items]; [n[index], n[index + d]] = [n[index + d], n[index]]; put(n); };
  return <FormPage title={exists ? item.name : 'Yeni iş'} sub={r && `${day(r.start)} – ${day(r.finish)}, ${num(Math.ceil(r.days))} iş günü`} submit="Tamam" onClose={close} fields={fields}
    initial={{ ...item, custom, ...Object.fromEntries(data.stages.map((s) => [`e_${s.key}`, item.effort[s.key]])), ...Object.assign({}, ...data.stages.map((s) => toForm(item.overrides[s.key], `${s.key}_`))) }}
    extra={exists && <div className="actions"><button type="button" className="btn" disabled={index === 0} onClick={() => swap(-1)}>Yukarı al</button><button type="button" className="btn" disabled={index === data.items.length - 1} onClick={() => swap(1)}>Aşağı al</button><button type="button" className="btn danger" onClick={() => put(data.items.filter((i) => i.key !== item.key).map((i) => ({ ...i, after: i.after.filter((k) => k !== item.key) })))}>İşi sil</button></div>}
    onSubmit={(v) => {
      const effort = Object.fromEntries(data.stages.map((s) => [s.key, v[`e_${s.key}`] ?? 0]).filter(([, x]) => x > 0));
      const overrides = !v.custom ? {} : Object.fromEntries(data.stages.map((s) => [s.key, fromForm(v, `${s.key}_`)] as const).filter(([, p]) => Object.values(p).some((x) => x != null)));
      const next: Item = { key: item.key, name: v.name, group: v.group, team: v.team, notBefore: v.notBefore, after: v.after, effort, overrides };
      put(exists ? data.items.map((x) => (x.key === item.key ? next : x)) : [...data.items, next]);
    }} />;
}

function DefaultsTab({ c }: { c: C }) {
  const { data, open } = c;
  const send = useSend('Yeni planlar artık böyle başlayacak');
  return (
    <>
      <Card title="Genel" action={<button className="btn small" onClick={() => open('genel')}>Değiştir</button>}>
        <Row title="Plan başlangıcı" right={day(data.start)} /><Row title="Ekip bir sonraki işe ne zaman geçer?" right={data.flow === 'TEAM' ? 'İş tamamen bitince' : 'Kişi boşa çıkınca'} />
      </Card>
      <div className="grid two">{data.stages.map((s) => (
        <Card key={s.key} title={s.name} sub={s.after.length ? `${s.after.map((k) => data.stages.find((x) => x.key === k)?.name).join(' ve ')} aşamasından sonra` : 'İlk aşama'} action={<button className="btn small" onClick={() => open(`asama:${s.key}`)}>Değiştir</button>}>
          {paramsFor(s.after).map(([k, label]) => <Row key={k} title={<span style={{ fontWeight: 400 }}>{label}</span>} right={`%${num(pct(s.params[k]) ?? 0)}`} />)}
          <Row title={<span style={{ fontWeight: 400 }}>100 adam-günlük iş kaç günde biter?</span>} sub={[1, 2, 3, 5, 10].map((n) => `${n} kişi: ${Math.round(100 / teamPower(n, s.params.decay ?? 1))}`).join(', ')} />
        </Card>
      ))}</div>
      <div className="actions"><button className="btn" onClick={() => open('asama:yeni')}>Aşama ekle</button><button className="btn" disabled={send.isPending} onClick={() => send.mutate({ path: '/plans/template', method: 'PUT', body: data })}>Yeni planlar böyle başlasın</button></div>
      <p className="muted">Bunlar başlangıç değerleridir, kesin kural değildir. Tek bir iş için farklı değer gerekiyorsa o işin içinden girin.</p>
    </>
  );
}

function stagePage(c: C) {
  const { data, change, sub, open } = c;
  const close = () => open(null);
  if (sub === 'genel')
    return <FormPage title="Genel varsayımlar" submit="Tamam" onClose={close} initial={data} fields={[{ name: 'start', label: 'Plan başlangıcı', type: 'date', required: true }, { name: 'flow', label: 'Ekip bir sonraki işe ne zaman geçer?', type: 'select', options: [{ value: 'TEAM', label: 'İş tamamen bitince, ekipçe' }, { value: 'ROLE', label: 'Kişi boşa çıkınca, beklemeden' }] }]}
      onSubmit={(v) => { change({ ...data, start: v.start, flow: v.flow }); close(); }} />;
  if (!sub?.startsWith('asama:')) return null;
  const stage = data.stages.find((s) => s.key === sub.slice(6));
  const before = stage ? data.stages.slice(0, data.stages.indexOf(stage)) : data.stages;
  const used = stage && (data.items.some((i) => i.effort[stage.key]) || data.teams.some((t) => t.members.some((m) => m.role === stage.key)));
  return <FormPage title={stage ? stage.name : 'Yeni aşama'} submit="Tamam" onClose={close}
    fields={[{ name: 'name', label: 'Aşamanın adı', required: true }, { name: 'after', label: 'Hangi aşamalardan sonra gelir?', type: 'multi', pick: before.map((s) => ({ id: s.key, label: s.name })) }, ...PARAMS.map(([k, label, hint, chained]): FieldSpec => ({ name: k, label, hint, type: 'number', required: true, show: (v) => !chained || v.after.length > 0 }))]}
    initial={stage ? { name: stage.name, after: stage.after, ...toForm(stage.params) } : { after: data.stages.length ? [data.stages[data.stages.length - 1].key] : [], decay: 70, risk: 5, overlap: 0, drag: 0 }}
    extra={stage && data.stages.length > 1 && (used ? <p className="muted">Bu aşamada kişi veya girilmiş iş olduğu için silinemez.</p> : <div className="actions"><button type="button" className="btn danger" onClick={() => { change({ ...data, stages: data.stages.filter((s) => s !== stage).map((s) => ({ ...s, after: s.after.filter((a) => a !== stage.key) })) }); close(); }}>Aşamayı sil</button></div>)}
    onSubmit={(v) => {
      const p = fromForm(v);
      const next: Stage = { key: stage?.key ?? newKey(), name: v.name, after: v.after, params: { ...p, overlap: p.overlap ?? 0, drag: p.drag ?? 0 } };
      change({ ...data, stages: stage ? data.stages.map((s) => (s === stage ? next : s)) : [...data.stages, next] });
      close();
    }} />;
}
