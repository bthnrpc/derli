import { useState } from 'react';
import { FilterBox } from '../../filter';
import { Link, useNavigate, useParams, useSearchParams } from 'react-router-dom';
import { type Me, type Option, useDefs, useGet, useSend, may } from '../../api';
import { Bars, Chart, seriesColor } from '../../charts';
import { day, duration, fold, moment, num, today } from '../../format';
import { Card, ConfirmButton, Facts, type FieldSpec, FormPage, Loaded, Page, Row, Stat, Table, useSub, Tabs } from '../../ui';
import { PlacesToday } from './WorkPlan';
import { ExtraCard } from '../Extra';
import { Files } from '../Collab';
import type { Department } from './Organization';
import { ExpiringDocs, RecordCards, useRecordForm } from './Records';
import type { PersonDto, WorkTeam } from '../plan/types';
import { code, type Entry, hours, type Leave, type MonthSheet, type Sheet, type Work } from './types';

type Tab = 'liste' | 'puantaj' | 'izin' | 'ekip';
const monthName = (m: string) => new Date(`${m}-01T00:00`).toLocaleDateString('tr-TR', { month: 'long', year: 'numeric' });
const shift = (m: string, n: number) => { const d = new Date(Number(m.slice(0, 4)), Number(m.slice(5, 7)) - 1 + n, 1); return `${d.getFullYear()}-${String(d.getMonth() + 1).padStart(2, '0')}`; };
export const MonthPicker = ({ value, onChange }: { value: string; onChange: (m: string) => void }) => (
  <div className="month-picker"><button className="btn small" data-view aria-label="Önceki ay" onClick={() => onChange(shift(value, -1))}>‹</button><b>{monthName(value)}</b><button className="btn small" data-view aria-label="Sonraki ay" onClick={() => onChange(shift(value, 1))}>›</button></div>
);

export function Staff({ me }: { me: Me }) {
  const [params, setParams] = useSearchParams();
  const [sub, open] = useSub();
  const personel = me.modules.includes('personel');
  const people = useGet<PersonDto[]>('/people');
  const teams = useGet<WorkTeam[]>('/teams');
  const leaves = useGet<Leave[]>('/staff/leaves', personel);
  const send = useSend('Kaydedildi');
  const [q, setQ] = useState('');
  const [team, setTeam] = useState('');
  const close = () => open(null);
  const tab = (params.get('t') ?? 'liste') as Tab;
  if (!people.data || !teams.data) return <Page title="Çalışanlar"><Loaded q={people}>{() => null}</Loaded></Page>;
  if (sub?.startsWith('ekip:')) {
    const t = teams.data.find((x) => String(x.id) === sub.slice(5));
    return <FormPage title={t ? t.name : 'Yeni ekip'} busy={send.isPending} onClose={close} initial={t} fields={[{ name: 'name', label: 'Ekibin adı', required: true, hint: 'Örn. Analiz, Backend, Saha servis. Planda aşamayla aynı adı taşırsa kendiliğinden eşleşir.' }]}
      onSubmit={(v) => send.mutate({ path: t ? `/teams/${t.id}` : '/teams', method: t ? 'PUT' : 'POST', body: v }, { onSuccess: close })} />;
  }
  if (sub === 'izin') return <LeaveForm me={me} people={people.data.filter((p) => p.active)} onClose={close} />;
  const name = (x: number) => teams.data!.find((t) => t.id === x)?.name;
  const skills = (p: PersonDto) => p.skills.map((s) => `${name(s.teamId)} (${num(s.power)})`).join(', ');
  const rows = people.data.filter((p) => (!team || p.skills.some((s) => String(s.teamId) === team)) && fold(`${p.name} ${p.title ?? ''} ${p.departmentName ?? ''} ${p.phone ?? ''}`).includes(fold(q)));
  const waiting = (leaves.data ?? []).filter((l) => l.status === 'REQUESTED').length;
  return (
    <Page title="Çalışanlar" action={<>{personel && <button className="btn small" onClick={() => open('izin')}>İzin gir</button>}<Link className="btn small primary" to="/calisanlar/yeni">Yeni çalışan</Link></>}>
      <Tabs value={tab} onChange={(t) => setParams({ t }, { replace: true })} options={[['liste', 'Çalışanlar', people.data.filter((p) => p.active).length], ...(personel ? [['puantaj', 'Puantaj ve mesai'], ['izin', 'İzinler', waiting || undefined]] as [Tab, string, number?][] : []), ['ekip', 'Ekipler', teams.data.length]]} />
      {tab === 'liste' && <>
        <FilterBox q={q} onQ={setQ} placeholder="Ad, görev, telefon ara" groups={[{ label: 'Ekip', value: team, onChange: setTeam, options: [['', 'Tüm ekipler'], ...teams.data.map((t): [string, string] => [String(t.id), t.name])] }]} />
        <Table rows={rows} rowKey={(p) => p.id} to={(p) => `/calisanlar/${p.id}`} faded={(p) => !p.active} csv="calisanlar" empty="Çalışan yok."
          columns={[{ head: 'Ad', cell: (p) => p.name, text: (p) => p.name, sort: (p) => p.name }, { head: 'Görev', cell: (p) => p.title, text: (p) => p.title ?? '', sort: (p) => p.title ?? '' }, { head: 'Bölüm', cell: (p) => p.departmentName, text: (p) => p.departmentName ?? '', sort: (p) => p.departmentName ?? '' }, { head: 'Ekip ve güç', cell: (p) => skills(p) || <span className="muted">Ekibi yok</span>, text: skills }, { head: 'Telefon', cell: (p) => p.phone, text: (p) => p.phone ?? '' },
            { head: 'Giriş hesabı', cell: (p) => p.userName ?? <span className="muted">Yok</span>, text: (p) => p.userName ?? '' }, { head: 'Yıllık izin', num: true, cell: (p) => `${p.annualLeaveDays} gün`, text: (p) => p.annualLeaveDays, sort: (p) => p.annualLeaveDays }]}
          phone={(p) => ({ title: p.name, sub: [p.title, skills(p)].filter(Boolean).join(', ') || 'Ekibi yok', right: '›' })} />
      </>}
      {tab === 'liste' && personel && <ExpiringDocs />}
      {tab === 'puantaj' && <Timesheet />}
      {tab === 'izin' && <Loaded q={leaves}>{(l) => <LeaveList rows={l} manager showPerson />}</Loaded>}
      {tab === 'ekip' && <><div className="actions"><button className="btn" onClick={() => open('ekip:yeni')}>Yeni ekip</button></div><Card title="Ekipler" sub="Servis ve projede hangi işi kimin yapabileceğini belirler">{teams.data.map((t) => <Row key={t.id} onClick={() => open(`ekip:${t.id}`)} title={t.name} sub={people.data!.filter((p) => p.active && p.skills.some((s) => s.teamId === t.id)).map((p) => p.name).join(', ')} right="›" />)}</Card></>}
    </Page>
  );
}

function Timesheet() {
  const [month, setMonth] = useState(today().slice(0, 7));
  const q = useGet<MonthSheet>(`/staff/month/${month}`);
  const navigate = useNavigate();
  const m = q.data?.month === month ? q.data : undefined;
  const sum = (k: keyof Sheet['totals']) => (m?.people ?? []).reduce((s, p) => s + p.totals[k], 0);
  return (
    <>
      <div className="toolbar"><MonthPicker value={month} onChange={setMonth} /></div>
      {!m ? <Loaded q={q}>{() => null}</Loaded> : <>
        <div className="stats"><Stat label="Bu ay çalışılacak" value={`${m.workDays} gün`} hint={`${num(m.workHours)} saat, tatiller düşüldü`} /><Stat label="Fazla mesai" value={`${num(Math.round(sum('overtime') * 10) / 10)} saat`} hint={`Haftada ${num(m.rules.calendar.weeklyLimitHours)} saatin üstü`} /><Stat label="Tatil ve pazar çalışması" value={`${num(Math.round((sum('holiday') + sum('restDay')) * 10) / 10)} saat`} /><Stat label="Eksik" value={`${num(Math.round(sum('missing') * 10) / 10)} saat`} alert={sum('absentDays') > 0} hint={sum('absentDays') ? `${sum('absentDays')} devamsız gün` : undefined} /></div>
        <section className="card"><div className="card-head"><div><h2>Puantaj cetveli</h2><p>Sayılar çalışılan saattir. RT resmî tatil, D devamsız, harfler izin türüdür. Bir kişiye tıklayıp saatleri düzeltebilirsiniz.</p></div></div>
          <div className="sheet-scroll"><table className="sheet"><thead><tr><th>Çalışan</th>{m.people[0]?.days.map((d) => <th key={d.date} className={new Date(`${d.date}T00:00`).getDay() % 6 === 0 ? 'off' : ''}>{Number(d.date.slice(8))}<small>{new Date(`${d.date}T00:00`).toLocaleDateString('tr-TR', { weekday: 'narrow' })}</small></th>)}</tr></thead>
            <tbody>{m.people.map((s) => <tr key={s.person.id} className="link" onClick={() => navigate(`/calisanlar/${s.person.id}?ay=${month}`)}><td><Link to={`/calisanlar/${s.person.id}?ay=${month}`}>{s.person.name}</Link></td>{s.days.map((d) => { const [c, tone, tip] = code(d, today()); return <td key={d.date} title={`${day(d.date)}: ${tip}`}>{c && <span className={tone && `cell-code ${tone}`}>{c}</span>}</td>; })}</tr>)}</tbody></table></div></section>
        <Table rows={m.people} rowKey={(s) => s.person.id} to={(s) => `/calisanlar/${s.person.id}?ay=${month}`} csv={`puantaj-${month}`} empty="Bu ay çalışan yok."
          columns={[
            { head: 'Çalışan', cell: (s) => s.person.name, text: (s) => s.person.name, sort: (s) => s.person.name }, ...([['Çalışılan', 'worked'], ['Normal', 'normal'], ['Fazla süreli', 'extra'], ['Fazla mesai', 'overtime'], ['Pazar', 'restDay'], ['Resmî tatil', 'holiday'], ['Eksik', 'missing']] as const).map(([head, k]) => ({ head, num: true, cell: (s: Sheet) => (s.totals[k] ? <span className={k === 'missing' ? 'neg' : ''}>{hours(s.totals[k])}</span> : '–'), text: (s: Sheet) => s.totals[k], sort: (s: Sheet) => s.totals[k] })),
            { head: 'Mesai karşılığı', num: true, cell: (s) => (s.paidEquivalent ? hours(s.paidEquivalent) : '–'), text: (s) => s.paidEquivalent, sort: (s) => s.paidEquivalent }, { head: 'SGK günü', num: true, cell: (s) => s.sgkDays, text: (s) => s.sgkDays }, { head: 'İşe yazılan', num: true, cell: (s) => (s.logged ? hours(s.logged) : '–'), text: (s) => s.logged, sort: (s) => s.logged },
            { head: 'Yıllık mesai', num: true, cell: (s) => <span className={s.yearOvertime > m.rules.calendar.yearlyOvertimeLimit ? 'neg' : ''}>{hours(s.yearOvertime)} / {num(m.rules.calendar.yearlyOvertimeLimit)}</span>, text: (s) => s.yearOvertime, sort: (s) => s.yearOvertime },
          ]}
          phone={(s) => ({ title: s.person.name, sub: `Fazla mesai ${hours(s.totals.overtime)}, eksik ${hours(s.totals.missing)} saat`, right: <>{hours(s.totals.worked)} saat<small>{s.sgkDays} SGK günü</small></> })} />
        <p className="muted">Mesai karşılığı, saatlerin ayarlardaki katsayılarla çarpılmış halidir. Ay ortasında bölünen haftanın fazla mesaisi, pazar gününün olduğu aya yazılır. Bordroya vermeden önce mali müşavirinize kontrol ettirin.</p>
        {m.people.some((s) => s.totals.overtime + s.totals.extra > 0) && <Card title="Kim ne kadar fazla çalıştı?" sub="Saat"><Bars max={Math.max(...m.people.map((s) => s.totals.overtime + s.totals.extra))} format={num} rows={m.people.filter((s) => s.totals.overtime + s.totals.extra > 0).sort((a, b) => b.totals.overtime + b.totals.extra - a.totals.overtime - a.totals.extra).map((s) => ({ key: String(s.person.id), label: s.person.name, value: s.totals.overtime + s.totals.extra }))} /></Card>}
      </>}
    </>
  );
}

const LEAVE = { REQUESTED: ['Onay bekliyor', 'amber'], APPROVED: ['Onaylandı', 'green'], REJECTED: ['Reddedildi', 'red'] } as const;
export function LeaveList({ rows, manager, showPerson }: { rows: Leave[]; manager: boolean; showPerson?: boolean }) {
  const send = useSend('Kaydedildi');
  return <Card title={showPerson ? 'İzin talepleri ve izinler' : 'İzinler'}>{rows.length ? rows.map((l) => (
    <Row key={l.id} title={showPerson ? l.personName : l.typeName} sub={[showPerson && l.typeName, l.fromDay === l.toDay ? day(l.fromDay) : `${day(l.fromDay)} – ${day(l.toDay)}`, `${num(l.days)} gün`, l.note].filter(Boolean).join(', ')}
      right={<><span className={`badge ${LEAVE[l.status][1]}`}>{LEAVE[l.status][0]}</span><span className="inline">
        {manager && l.status === 'REQUESTED' && <><button className="btn small primary" onClick={() => send.mutate({ path: `/staff/leaves/${l.id}/approve` })}>Onayla</button><button className="btn small" onClick={() => send.mutate({ path: `/staff/leaves/${l.id}/reject` })}>Reddet</button></>}
        {(manager || l.status === 'REQUESTED') && <ConfirmButton className="btn small quiet" label="Sil" confirm="Sil" question="İzin kaydı silinsin mi?" onConfirm={() => send.mutate({ path: `/staff/leaves/${l.id}`, method: 'DELETE' })} />}</span></>} />
  )) : <p className="muted">İzin kaydı yok.</p>}</Card>;
}

export function LeaveForm({ me, people, personId, onClose }: { me: Me; people?: PersonDto[]; personId?: number; onClose: () => void }) {
  const types = useDefs('LEAVE_TYPE');
  const manager = may(me, 'ik.hepsi');
  const send = useSend(manager ? 'İzin kaydedildi' : 'İzin talebiniz iletildi');
  if (!types.ready) return null;
  return <FormPage title={manager ? 'İzin gir' : 'İzin iste'} submit={manager ? 'Kaydet' : 'Talep et'} busy={send.isPending} onClose={onClose} initial={{ personId, fromDay: today(), toDay: today() }}
    fields={[...(people ? [{ name: 'personId', label: 'Kim?', type: 'pick' as const, required: true, pick: people.map((p) => ({ id: p.id, label: p.name })) }] : []), { name: 'typeId', label: 'İzin türü', type: 'select', required: true, options: types.options }, { name: 'fromDay', label: 'İlk gün', type: 'date', required: true, half: true }, { name: 'toDay', label: 'Son gün', type: 'date', required: true, half: true }, { name: 'halfDay', label: 'Yarım gün', type: 'check' }, { name: 'note', label: 'Not' }]}
    onSubmit={(v) => send.mutate({ path: '/staff/leaves', body: { ...v, personId: v.personId ?? personId ?? null, typeId: Number(v.typeId) } }, { onSuccess: onClose })} />;
}

export function NewStaff() {
  const navigate = useNavigate();
  return <StaffForm onClose={() => navigate('/calisanlar')} onSaved={(id) => navigate(`/calisanlar/${id}`, { replace: true })} />;
}

/** İş Kanunu'ndaki alt sınır; 18 yaş altı ve 50 yaş üstü farklıdır. */
function legalLeave(started: string | null) {
  if (!started) return null;
  const years = (Date.now() - Date.parse(started)) / (365.25 * 86_400_000);
  return years < 1 ? 'İlk yıl dolmadı' : `${years > 15 - 1e-6 ? 26 : years > 5 ? 20 : 14} gün`;
}

const DAYS = ['Pazartesi', 'Salı', 'Çarşamba', 'Perşembe', 'Cuma', 'Cumartesi', 'Pazar'];
function StaffForm({ person: p, onClose, onSaved }: { person?: PersonDto; onClose: () => void; onSaved: (id: number) => void }) {
  const teams = useGet<WorkTeam[]>('/teams');
  const users = useGet<Option[]>('/lookup/technicians');
  const deps = useGet<Department[]>('/departments');
  const kinds = useDefs('EMPLOYMENT_TYPE');
  const send = useSend<{ id: number }>('Çalışan kaydedildi');
  if (!teams.data || !users.data || !deps.data || !kinds.ready) return null;
  const fields: FieldSpec[] = [
    { name: 'name', label: 'Ad soyad', required: true, half: true, section: 'Kimlik' }, { name: 'title', label: 'Görevi', half: true, hint: 'Örn. Saha teknisyeni' }, { name: 'phone', label: 'Telefon', type: 'tel', half: true }, { name: 'email', label: 'E-posta', type: 'email', half: true },
    { name: 'departmentId', label: 'Bölüm', type: 'select', half: true, options: [{ value: '', label: 'Seçilmedi' }, ...deps.data.map((d) => ({ value: String(d.id), label: d.name }))] }, { name: 'employmentTypeId', label: 'Çalışma şekli', type: 'select', half: true, options: [{ value: '', label: 'Seçilmedi' }, ...kinds.options] },
    { name: 'emergencyName', label: 'Acil durumda aranacak kişi', half: true }, { name: 'emergencyPhone', label: 'Telefonu', type: 'tel', half: true },
    { name: 'userId', label: 'Giriş hesabı', type: 'select', options: [{ value: '', label: 'Yok, uygulamaya girmiyor' }, ...users.data.map((u) => ({ value: String(u.id), label: u.label }))], hint: 'Bağlanırsa işler ona atanır, yazdığı süreler burada görünür. Hesaplar Ayarlar, Kullanıcılar bölümünden açılır.' },
    ...teams.data.map((t, i): FieldSpec => ({ name: `t${t.id}`, label: t.name, type: 'number', half: true, section: i === 0 ? 'Hangi ekipte, ne kadar güçlü?' : undefined, hint: i === 0 ? '1 = standart kişi, 0,7 = yüzde 70 verim. Yapmıyorsa boş bırakın.' : undefined })),
    { name: 'startedOn', label: 'İşe giriş', type: 'date', half: true, section: 'Çalışma' }, { name: 'leftOn', label: 'Ayrılış', type: 'date', half: true }, { name: 'annualLeaveDays', label: 'Yıllık izin hakkı (gün)', type: 'int', required: true, half: true, hint: 'Yasal alt sınır: 1-5 yıl 14, 5-15 yıl 20, 15 yıl ve üstü 26 gün' },
    { name: 'own', label: 'Çalışma saatleri şirket düzeninden farklı', type: 'check', hint: 'Yarı zamanlı veya vardiyalı çalışanlar için' }, ...DAYS.map((d, i): FieldSpec => ({ name: `d${i}`, label: `${d} (saat)`, type: 'number', half: true, required: true, show: (v) => v.own })),
    { name: 'note', label: 'Not', type: 'area' }, { name: 'active', label: 'Çalışıyor', type: 'check' },
  ];
  return <FormPage title={p ? p.name : 'Yeni çalışan'} busy={send.isPending} onClose={onClose} fields={fields}
    initial={p ? { ...p, own: !!p.workWeek, ...Object.fromEntries(DAYS.map((_, i) => [`d${i}`, p.workWeek?.[i] ?? (i < 5 ? 8 : 0)])), ...Object.fromEntries(p.skills.map((s) => [`t${s.teamId}`, s.power])) } : { annualLeaveDays: 14, active: true, ...Object.fromEntries(DAYS.map((_, i) => [`d${i}`, i < 5 ? 8 : 0])) }}
    onSubmit={(v) => send.mutate({ path: p ? `/people/${p.id}` : '/people', method: p ? 'PUT' : 'POST', body: { ...v, userId: v.userId ? Number(v.userId) : null, departmentId: v.departmentId ? Number(v.departmentId) : null, employmentTypeId: v.employmentTypeId ? Number(v.employmentTypeId) : null, workWeek: v.own ? DAYS.map((_, i) => v[`d${i}`]) : null, skills: teams.data!.filter((t) => v[`t${t.id}`] > 0).map((t) => ({ teamId: t.id, power: v[`t${t.id}`] })) } }, { onSuccess: (r) => onSaved(r.id) })} />;
}

export function StaffPage({ me }: { me: Me }) {
  const { id } = useParams();
  const [params, setParams] = useSearchParams();
  const [sub, open] = useSub();
  const people = useGet<PersonDto[]>('/people');
  const teams = useGet<WorkTeam[]>('/teams');
  const personel = me.modules.includes('personel');
  const kinds = useDefs('EMPLOYMENT_TYPE');
  const record = useRecordForm(Number(id), sub, () => open(null));
  const p = people.data?.find((x) => x.id === Number(id));
  if (!p) return <Page title="Çalışan" back="/calisanlar"><Loaded q={people}>{() => <p className="hint">Çalışan bulunamadı.</p>}</Loaded></Page>;
  if (sub === 'duzenle') return <StaffForm person={p} onClose={() => open(null)} onSaved={() => open(null)} />;
  if (sub === 'izin') return <LeaveForm me={me} personId={p.id} onClose={() => open(null)} />;
  if (sub?.startsWith('saat:')) return <EntryForm personId={p.id} name={p.name} entryId={sub.slice(5)} month={params.get('ay') ?? today().slice(0, 7)} onClose={() => open(null)} />;
  if (record) return record;
  const month = params.get('ay') ?? today().slice(0, 7);
  const tab = params.get('t') ?? 'mesai';
  const info = <Card title="Bilgiler"><Facts items={[['Bölüm', p.departmentName], ['Çalışma şekli', kinds.name(p.employmentTypeId)], ['Telefon', p.phone], ['E-posta', p.email], ['İşe giriş', p.startedOn && day(p.startedOn)], ['Ayrılış', p.leftOn && day(p.leftOn)], ['Yıllık izin hakkı', `${p.annualLeaveDays} gün`], ['Kıdeme göre en az', legalLeave(p.startedOn)], ['Giriş hesabı', p.userName], ['Acil durumda', [p.emergencyName, p.emergencyPhone].filter(Boolean).join(', ')], ['Not', p.note]]} /></Card>;
  return (
    <Page title={p.name} sub={[p.title, p.departmentName, p.skills.map((s) => teams.data?.find((t) => t.id === s.teamId)?.name).join(', ')].filter(Boolean).join('. ')} back="/calisanlar" action={<>{p.phone && <a className="btn small" href={`tel:${p.phone.replace(/[^\d+]/g, '')}`}>Ara</a>}{personel && <button className="btn small" onClick={() => open('izin')}>İzin gir</button>}<button className="btn small" onClick={() => open('duzenle')}>Düzenle</button></>}>
      {personel && <Tabs value={tab} onChange={(t) => setParams({ t }, { replace: true })} options={[['mesai', 'Mesai ve izin'], ['ozluk', 'Özlük ve zimmet']]} />}
      {personel && tab === 'ozluk' && <div className="grid two"><div className="stack">{info}<ExtraCard entity="PERSON" id={p.id} /><Files entity="PERSON" id={p.id} me={me} /></div><div className="stack"><RecordCards personId={p.id} open={open} /></div></div>}
      {!personel ? info : tab === 'mesai' && <PersonMonth personId={p.id} month={month} onMonth={(m) => setParams({ ay: m }, { replace: true })} manager onEntry={(x) => open(`saat:${x}`)} />}
    </Page>
  );
}

function EntryForm({ personId, name, entryId, month, onClose }: { personId: number; name: string; entryId: string; month: string; onClose: () => void }) {
  const q = useGet<Entry[]>(`/staff/entries?personId=${personId}&month=${month}`);
  const send = useSend('Saatler kaydedildi');
  if (!q.data) return null;
  const e = q.data.find((x) => String(x.id) === entryId);
  return <FormPage title={e ? 'Saatleri düzelt' : 'Çalışma saati gir'} sub={name} busy={send.isPending} onClose={onClose}
    initial={e ? { day: e.day, start: e.startedAt.slice(11, 16), end: e.endedAt?.slice(11, 16), breakMinutes: e.breakMinutes, note: e.note } : { day: month === today().slice(0, 7) ? today() : `${month}-01`, start: '09:00', end: '18:00', breakMinutes: 60 }}
    fields={[{ name: 'day', label: 'Gün', type: 'date', required: true }, { name: 'start', label: 'Giriş', type: 'time', required: true, half: true }, { name: 'end', label: 'Çıkış', type: 'time', required: true, half: true, hint: 'Girişten küçükse ertesi gün sayılır.' }, { name: 'breakMinutes', label: 'Mola (dakika)', type: 'int', required: true }, { name: 'note', label: 'Not' }]}
    extra={e && <div className="actions"><ConfirmButton className="btn danger" label="Kaydı sil" confirm="Sil" question="Bu giriş çıkış kaydı silinsin mi?" onConfirm={() => send.mutate({ path: `/staff/entries/${e.id}`, method: 'DELETE' }, { onSuccess: onClose })} /></div>}
    onSubmit={(v) => send.mutate({ path: e ? `/staff/entries/${e.id}` : '/staff/entries', method: e ? 'PUT' : 'POST', body: { ...v, personId } }, { onSuccess: onClose })} />;
}

function PersonMonth({ personId, month, onMonth, manager, onEntry }: { personId: number; month: string; onMonth: (m: string) => void; manager: boolean; onEntry?: (id: string) => void }) {
  const q = useGet<MonthSheet>(`/staff/month/${month}?personId=${personId}`);
  const entries = useGet<Entry[]>(`/staff/entries?personId=${personId}&month=${month}`);
  const leaves = useGet<Leave[]>(`/staff/leaves?personId=${personId}`);
  const work = useGet<Work[]>(`/staff/work?personId=${personId}&month=${month}`);
  const s = q.data?.people[0];
  const m = q.data;
  return (
    <>
      <div className="toolbar"><MonthPicker value={month} onChange={onMonth} />{onEntry && <button className="btn small" onClick={() => onEntry('yeni')}>Saat gir</button>}</div>
      {!m || !s ? <Loaded q={q}>{() => <div className="card hint">Bu ay için kayıt yok.</div>}</Loaded> : <>
        <div className="stats"><Stat label="Çalışılan" value={`${hours(s.totals.worked)} saat`} hint={`${hours(s.totals.expected)} saat bekleniyor`} /><Stat label="Fazla mesai" value={`${hours(s.totals.overtime)} saat`} hint={`Bu yıl ${hours(s.yearOvertime)} / ${num(m.rules.calendar.yearlyOvertimeLimit)}`} alert={s.yearOvertime > m.rules.calendar.yearlyOvertimeLimit} /><Stat label="Eksik" value={`${hours(s.totals.missing)} saat`} hint={s.totals.absentDays ? `${s.totals.absentDays} devamsız gün` : undefined} alert={s.totals.absentDays > 0} /><Stat label="Kalan izin" value={`${num(s.leaveLeft)} gün`} hint={`${num(s.leaveUsed)} gün kullanıldı`} /><Stat label="İşe yazılan" value={`${hours(s.logged)} saat`} hint={s.totals.worked ? `Çalışılanın %${Math.round((s.logged / s.totals.worked) * 100)}'i` : undefined} /></div>
        <div className="grid main">
          <div className="stack">
            <Card title="Gün gün çalışma" sub="Saat"><Chart height={200} series={[{ key: 'w', name: 'Çalışılan saat', color: seriesColor(0) }]} data={s.days.map((d) => ({ label: String(Number(d.date.slice(8))), title: `${day(d.date)}${d.leave ? `, ${d.leave}` : ''}`, values: { w: d.worked } }))} /></Card>
            <Card title="Giriş çıkış">{(entries.data ?? []).length ? [...entries.data!].reverse().map((e) => <Row key={e.id} onClick={onEntry && (() => onEntry(String(e.id)))} title={day(e.day)} sub={[`${e.startedAt.slice(11, 16)} – ${e.endedAt?.slice(11, 16) ?? 'çıkış yok'}`, e.breakMinutes && `${e.breakMinutes} dk mola`, e.note].filter(Boolean).join(', ')} right={e.endedAt ? hours((Date.parse(e.endedAt) - Date.parse(e.startedAt)) / 3_600_000 - e.breakMinutes / 60) : <span className="badge amber">Açık</span>} />) : <p className="muted">Bu ay giriş çıkış kaydı yok.</p>}</Card>
          </div>
          <div className="stack">
            <Card title="Ay özeti"><Facts items={[['Normal çalışma', `${hours(s.totals.normal)} saat`], ['Fazla süreli çalışma', s.totals.extra > 0 && `${hours(s.totals.extra)} saat × ${num(m.rules.extraRate)}`], ['Fazla mesai', s.totals.overtime > 0 && `${hours(s.totals.overtime)} saat × ${num(m.rules.overtimeRate)}`], ['Pazar çalışması', s.totals.restDay > 0 && `${hours(s.totals.restDay)} saat × ${num(m.rules.restDayRate)}`], ['Resmî tatil çalışması', s.totals.holiday > 0 && `${hours(s.totals.holiday)} saat × ${num(m.rules.holidayRate)}`], ['Mesai karşılığı', s.paidEquivalent > 0 && `${hours(s.paidEquivalent)} saat`], ['SGK günü', s.sgkDays], ['Kalan mesai izni', s.compLeft > 0 && `${hours(s.compLeft)} saat`]]} />{manager && <Settle s={s} month={month} mode={m.rules.overtimeMode} />}</Card>
            <LeaveList rows={leaves.data ?? []} manager={manager} />
            <Card title="Ne üzerinde çalıştı?" sub="Servis ve projeye yazılan süreler">{(work.data ?? []).length ? work.data!.slice(0, 30).map((w, i) => <Row key={i} to={w.link} title={w.title} sub={[w.kind, w.code, day(w.date), w.note].filter(Boolean).join(', ')} right={duration(w.minutes)} />) : <p className="muted">Bu ay süre yazılmamış.</p>}</Card>
          </div>
        </div>
      </>}
    </>
  );
}

/** Ay kapanışı: fazla mesainin karşılığı ücret mi, izin mi? Kapanan ayın saatleri kilitlenir. */
function Settle({ s, month, mode }: { s: Sheet; month: string; mode: 'PAY' | 'LEAVE' }) {
  const send = useSend('Kaydedildi');
  if (s.settled) return <div className="actions"><span><b>Ay kapatıldı.</b> {s.settled.hours > 0 && `${hours(s.settled.hours)} saat ${s.settled.mode === 'PAY' ? 'ücret olarak ödenecek.' : 'mesai iznine eklendi.'}`}</span><ConfirmButton className="btn small quiet" label="Kapanışı geri al" confirm="Geri al" question="Ayın saatleri yeniden değiştirilebilir olacak." onConfirm={() => send.mutate({ path: `/staff/month/${month}/settle/${s.person.id}`, method: 'DELETE' })} /></div>;
  if (month >= today().slice(0, 7)) return null;
  const go = (x: 'PAY' | 'LEAVE') => send.mutate({ path: `/staff/month/${month}/settle`, body: { personId: s.person.id, mode: x } });
  const choices: ['PAY' | 'LEAVE', string][] = s.paidEquivalent > 0 ? [['PAY', 'Ücret olarak kapat'], ['LEAVE', 'İzin olarak kapat']] : [['PAY', 'Ayı kapat']];
  return <div className="actions">{choices.map(([x, l]) => <ConfirmButton key={x} className={x === mode || choices.length === 1 ? 'btn small primary' : 'btn small'} label={l} confirm="Kapat" question={`${monthName(month)} kapatılacak, saatler kilitlenecek.${s.paidEquivalent > 0 ? ` ${hours(s.paidEquivalent)} saatlik karşılık ${x === 'PAY' ? 'ücrete' : 'mesai iznine'} yazılacak.` : ''}`} onConfirm={() => go(x)} />)}</div>;
}

export interface ClockState { personId: number | null; open: Entry | null; today: Entry[]; leaveLeft: number; compLeft: number }
/** İşe giriş çıkış düğmesi; çalışan kaydına bağlı olmayan hesapta görünmez. */
export function Clock({ here }: { here?: boolean }) {
  const q = useGet<ClockState>('/staff/me');
  const send = useSend();
  if (!q.data?.personId) return null;
  const { open } = q.data;
  return (
    <section className="card clock"><div><h2>{open ? 'Çalışıyorsunuz' : 'Mesai'}</h2><p className="muted">{open ? `Giriş ${moment(open.startedAt)}` : q.data.today.length ? `Bugün ${q.data.today.map((e) => `${e.startedAt.slice(11, 16)}–${e.endedAt?.slice(11, 16)}`).join(', ')}` : 'Bugün giriş yapmadınız'}</p></div>
      <div className="inline">{!here && <Link className="btn" to="/mesaim">Mesaim</Link>}<button className={open ? 'btn' : 'btn primary'} disabled={send.isPending} onClick={() => send.mutate({ path: '/staff/clock' })}>{open ? 'Çıkış yap' : 'Giriş yap'}</button></div></section>
  );
}

export function MyTime({ me }: { me: Me }) {
  const q = useGet<ClockState>('/staff/me');
  const [month, setMonth] = useState(today().slice(0, 7));
  const [sub, open] = useSub();
  if (sub === 'izin') return <LeaveForm me={me} personId={q.data?.personId ?? undefined} onClose={() => open(null)} />;
  return (
    <Page title="Mesaim ve izinlerim" action={!!q.data?.personId && <button className="btn small" onClick={() => open('izin')}>İzin iste</button>}>
      <Loaded q={q}>{(d) => d.personId ? <><Clock here /><Card title="Bugün kim nerede"><PlacesToday link /></Card><PersonMonth personId={d.personId} month={month} onMonth={setMonth} manager={false} /></> : <div className="card hint">Hesabınız bir çalışan kaydına bağlı değil. Yönetici Çalışanlar ekranından bağlayabilir.</div>}</Loaded>
    </Page>
  );
}
