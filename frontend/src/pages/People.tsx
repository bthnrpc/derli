import { useState } from 'react';
import { useGet, useSend } from '../api';
import { day, fold, num } from '../format';
import { Card, type FieldSpec, FormPage, Loaded, Page, Row, Search, Select, Table, useSub } from '../ui';
import type { PersonDto, WorkTeam } from './plan/types';

export function People() {
  const people = useGet<PersonDto[]>('/people');
  const teams = useGet<WorkTeam[]>('/teams');
  const [q, setQ] = useState('');
  const [team, setTeam] = useState('');
  const [sub, open] = useSub();
  const send = useSend('Kaydedildi');
  const close = () => open(null);
  const done = { onSuccess: close };
  if (!teams.data || !people.data) return <Page title="Kişiler ve ekipler"><Loaded q={people}>{() => null}</Loaded></Page>;
  const [what, id, part] = (sub ?? '').split(':');
  if (what === 'ekip') {
    const t = teams.data.find((x) => String(x.id) === id);
    return <FormPage title={t ? t.name : 'Yeni ekip'} busy={send.isPending} onClose={close} initial={t} fields={[{ name: 'name', label: 'Ekibin adı', required: true, hint: 'Aşamayla aynı adı verirseniz (ör. Analiz) yeni detaylı planlarda kendiliğinden eşleşir.' }]}
      onSubmit={(v) => send.mutate({ path: t ? `/teams/${t.id}` : '/teams', method: t ? 'PUT' : 'POST', body: v }, done)} />;
  }
  if (what === 'kisi') {
    const p = people.data.find((x) => String(x.id) === id);
    const save = (b: Omit<PersonDto, 'id'>) => send.mutate({ path: p ? `/people/${p.id}` : '/people', method: p ? 'PUT' : 'POST', body: b }, done);
    if (p && part === 'izin') return <FormPage title="İzin ekle" sub={p.name} submit="Ekle" busy={send.isPending} onClose={close} fields={[{ name: 'from', label: 'İlk gün', type: 'date', required: true, half: true }, { name: 'to', label: 'Son gün', type: 'date', required: true, half: true }]}
      onSubmit={(v) => { const [from, to] = [v.from, v.to].sort(); save({ ...p, leaves: [...p.leaves, { from, to }] }); }} />;
    return <FormPage title={p ? p.name : 'Yeni kişi'} busy={send.isPending} onClose={close} initial={p ? { ...p, ...Object.fromEntries(p.skills.map((s) => [`t${s.teamId}`, s.power])) } : { annualLeaveDays: 14, active: true }}
      fields={[{ name: 'name', label: 'Ad soyad', required: true, half: true }, { name: 'annualLeaveDays', label: 'Yılda kaç gün izinli?', type: 'int', required: true, half: true },
        ...teams.data.map((t, i): FieldSpec => ({ name: `t${t.id}`, label: t.name, type: 'number', half: true, section: i === 0 ? 'Hangi ekipte, ne kadar güçlü?' : undefined, hint: i === 0 ? '1 = standart kişi, 0,7 = yüzde 70 verim. Yapmıyorsa boş bırakın.' : undefined })), { name: 'active', label: 'Çalışıyor', type: 'check' }]}
      extra={p && <Card title="Tarihi belli izinler" action={<button type="button" className="btn small" onClick={() => open(`kisi:${p.id}:izin`)}>İzin ekle</button>}>{p.leaves.length ? p.leaves.map((l, i) => <Row key={i} title={`${day(l.from)} – ${day(l.to)}`} right={<button type="button" className="btn small quiet" onClick={() => save({ ...p, leaves: p.leaves.filter((_, j) => j !== i) })}>Sil</button>} />) : <p className="muted">Girilmedi. Yıllık izin hakkı yıla yayılarak düşülür.</p>}</Card>}
      onSubmit={(v) => save({ name: v.name, annualLeaveDays: v.annualLeaveDays, active: v.active, leaves: p?.leaves ?? [], skills: teams.data!.filter((t) => v[`t${t.id}`] > 0).map((t) => ({ teamId: t.id, power: v[`t${t.id}`] })) })} />;
  }
  const name = (x: number) => teams.data!.find((t) => t.id === x)?.name;
  const rows = people.data.filter((p) => (!team || p.skills.some((s) => String(s.teamId) === team)) && fold(p.name).includes(fold(q)));
  const skills = (p: PersonDto) => p.skills.map((s) => `${name(s.teamId)} (${num(s.power)})`).join(', ');
  return (
    <Page title="Kişiler ve ekipler" sub="Detaylı planlar bu listeden kişi alır" action={<><button className="btn small" onClick={() => open('ekip:yeni')}>Yeni ekip</button><button className="btn small primary" disabled={!teams.data.length} onClick={() => open('kisi:yeni')}>Yeni kişi</button></>}>
      <div className="grid main">
        <div className="stack">
          <div className="toolbar"><Search value={q} onChange={setQ} placeholder="Kişi ara" /><Select label="Ekip" value={team} onChange={setTeam} options={[{ value: '', label: 'Tüm ekipler' }, ...teams.data.map((t) => ({ value: String(t.id), label: t.name }))]} /></div>
          <Table rows={rows} rowKey={(p) => p.id} to={(p) => `/kisiler?s=kisi:${p.id}`} faded={(p) => !p.active} csv="kisiler" empty={teams.data.length ? 'Henüz kişi yok.' : 'Önce ekipleri ekleyin: Analiz, Backend, Test gibi.'}
            columns={[{ head: 'Ad', cell: (p) => p.name, text: (p) => p.name, sort: (p) => p.name }, { head: 'Ekip ve güç', cell: (p) => skills(p) || <span className="neg">Ekibi yok</span>, text: skills }, { head: 'Yıllık izin', num: true, cell: (p) => `${p.annualLeaveDays} gün`, text: (p) => p.annualLeaveDays }, { head: 'Tarihli izin', num: true, cell: (p) => p.leaves.length || '–', text: (p) => p.leaves.length }]}
            phone={(p) => ({ title: p.name, sub: skills(p) || 'Ekibi yok', right: '›' })} />
        </div>
        <Card title="Ekipler" sub="Herkes yalnızca kendi ekibinin işini alır">{teams.data.length ? teams.data.map((t) => <Row key={t.id} onClick={() => open(`ekip:${t.id}`)} title={t.name} right={`${people.data!.filter((p) => p.active && p.skills.some((s) => s.teamId === t.id)).length} kişi`} />) : <p className="muted">Henüz ekip yok.</p>}</Card>
      </div>
    </Page>
  );
}
