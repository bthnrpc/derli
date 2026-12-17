import { day, num } from '../../format';
import { Card, type FieldSpec, FormPage, Page, Row } from '../../ui';
import type { Ctx } from './Editor';
import { type Member, newKey, pct, type Period, type PlanData, type PlanResult } from './types';

type C = Ctx<PlanData, PlanResult>;
const periodFields: FieldSpec[] = [
  { name: 'power', label: 'Ne kadar güçlü?', type: 'number', required: true, half: true, hint: '1 = standart kişi, 0,7 = yüzde 70 verim' }, { name: 'allocation', label: 'Zamanının yüzde kaçı?', type: 'number', required: true, half: true, hint: 'Yarı zamanlıysa 50' },
  { name: 'from', label: 'Başlangıç', type: 'date', half: true, hint: 'Boşsa baştan beri' }, { name: 'to', label: 'Ayrılış', type: 'date', half: true, hint: 'Boşsa sonuna kadar' },
];
const readPeriod = (v: Record<string, any>): Period => ({ from: v.from, to: v.to, power: v.power, allocation: v.allocation / 100 });
export const when = (p: { from: string | null; to: string | null }) => (p.from || p.to ? `${p.from ? day(p.from) : 'Baştan'} – ${p.to ? day(p.to) : 'sona kadar'}` : 'Plan boyunca');

export function TeamsTab({ c }: { c: C }) {
  const { data, result, open } = c;
  const role = (k: string) => data.stages.find((s) => s.key === k)?.name ?? 'Görevi yok';
  return (
    <>
      <div className="grid two">{data.teams.map((t) => (
        <Card key={t.key} title={t.name} action={<><button className="btn small quiet" onClick={() => open(`ekip:${t.key}`)}>Ad</button><button className="btn small" onClick={() => open(`kisi:${t.key}:yeni`)}>Kişi ekle</button></>}>
          {t.members.length === 0 && <p className="muted">Bu ekipte kimse yok.</p>}
          {t.members.map((m) => {
            const load = result?.members.find((l) => l.team === t.key && l.member === m.key);
            const last = m.periods[m.periods.length - 1];
            return <Row key={m.key} onClick={() => open(`kisi:${t.key}:${m.key}`)} title={m.name} sub={`${role(m.role)}, güç ${num(last.power)}, zamanının %${pct(last.allocation)}'i. ${m.periods.length > 1 ? `${m.periods.length} dönem` : when(last)}`}
              right={load && <><span className={load.busy < 0.4 ? 'neg' : ''}>%{Math.round(load.busy * 100)}</span><small>{load.overtimeHours > 0 ? `${num(load.overtimeHours)} saat mesai` : 'dolu'}</small></>} />;
          })}
        </Card>
      ))}</div>
      <div className="actions"><button className="btn" onClick={() => open('ekip:yeni')}>Ekip ekle</button></div>
    </>
  );
}

export function memberPage(c: C) {
  const { data, change, sub, open } = c;
  const close = () => open(null);
  const [what, teamKey, memberKey, part] = (sub ?? '').split(':');
  if (what === 'ekip') {
    const t = data.teams.find((x) => x.key === teamKey);
    return <FormPage title={t ? 'Ekibin adı' : 'Yeni ekip'} submit="Tamam" onClose={close} initial={{ name: t?.name }} fields={[{ name: 'name', label: 'Ad', required: true }]}
      onSubmit={(v) => { change({ ...data, teams: t ? data.teams.map((x) => (x === t ? { ...x, name: v.name } : x)) : [...data.teams, { key: newKey(), name: v.name, members: [] }] }); close(); }} />;
  }
  if (what !== 'kisi') return null;
  const team = data.teams.find((t) => t.key === teamKey);
  if (!team) return null;
  const patch = (f: (m: Member[]) => Member[]) => change({ ...data, teams: data.teams.map((t) => (t === team ? { ...t, members: f(t.members) } : t)) });
  const info: FieldSpec[] = [{ name: 'name', label: 'Ad', required: true }, { name: 'role', label: 'Ne iş yapar?', type: 'select', half: true, options: data.stages.map((s) => ({ value: s.key, label: s.name })) }, { name: 'annualLeaveDays', label: 'Yılda kaç gün izinli?', type: 'int', required: true, half: true, hint: 'Tarihi belli olmayan izinler yıla yayılarak düşülür.' }];
  const m = team.members.find((x) => x.key === memberKey);
  if (!m) return <FormPage title="Kişi ekle" sub={team.name} submit="Ekle" onClose={close} initial={{ power: 1, allocation: 100, annualLeaveDays: 14 }} fields={[...info, ...periodFields]}
    onSubmit={(v) => { patch((l) => [...l, { key: newKey(), name: v.name, role: v.role, annualLeaveDays: v.annualLeaveDays, leaves: [], periods: [readPeriod(v)] }]); close(); }} />;
  const save = (x: Member) => patch((l) => l.map((y) => (y.key === m.key ? x : y)));
  const go = (p: string) => open(`kisi:${teamKey}:${memberKey}:${p}`);
  if (part === 'bilgi') return <FormPage title={m.name} submit="Tamam" onClose={close} initial={m} fields={info} onSubmit={(v) => { save({ ...m, ...v }); close(); }} />;
  if (part === 'izin') return <FormPage title="İzin ekle" sub={m.name} submit="Ekle" onClose={close} fields={[{ name: 'from', label: 'İlk gün', type: 'date', required: true, half: true }, { name: 'to', label: 'Son gün', type: 'date', required: true, half: true }]} onSubmit={(v) => { const [from, to] = [v.from, v.to].sort(); save({ ...m, leaves: [...m.leaves, { from, to }] }); close(); }} />;
  if (part) {
    const i = Number(part);
    const p = m.periods[i];
    return <FormPage title={p ? 'Dönemi düzenle' : 'Yeni dönem'} sub={m.name} submit="Tamam" onClose={close} fields={periodFields} initial={p ? { ...p, allocation: pct(p.allocation) } : { power: 1, allocation: 100 }} onSubmit={(v) => { save({ ...m, periods: p ? m.periods.map((x, j) => (j === i ? readPeriod(v) : x)) : [...m.periods, readPeriod(v)] }); close(); }} />;
  }
  return (
    <Page title={m.name} sub={team.name} onBack={close} narrow action={<button className="btn small" onClick={() => go('bilgi')}>Düzenle</button>}>
      <Card title="Çalıştığı dönemler" action={<button className="btn small" onClick={() => go(String(m.periods.length))}>Dönem ekle</button>}>
        {m.periods.map((p, i) => <Row key={i} onClick={() => go(String(i))} title={when(p)} sub={`Güç ${num(p.power)}, zamanının %${pct(p.allocation)}'i`} right="›" />)}
        {m.periods.length > 1 && <p><button className="btn small" onClick={() => save({ ...m, periods: m.periods.slice(0, -1) })}>Son dönemi sil</button></p>}
        <p className="muted">Yeni gelen biri ilk haftalarda yavaşsa, o tarihler için düşük güçlü bir dönem ekleyin. Çakışan günlerde sonra eklenen geçerlidir.</p>
      </Card>
      <Card title="İzinler" action={<button className="btn small" onClick={() => go('izin')}>İzin ekle</button>}>
        {m.leaves.map((l, i) => <Row key={i} title={`${day(l.from)} – ${day(l.to)}`} right={<button className="btn small quiet" onClick={() => save({ ...m, leaves: m.leaves.filter((_, j) => j !== i) })}>Sil</button>} />)}
        <p className="muted">Yılda {m.annualLeaveDays} gün izin hesaba katılıyor. Tarihi girilenler bundan düşülür, kalanı yıla yayılır.</p>
      </Card>
      <div className="actions"><button className="btn danger" onClick={() => { patch((l) => l.filter((x) => x.key !== m.key)); close(); }}>Ekipten çıkar</button></div>
    </Page>
  );
}
