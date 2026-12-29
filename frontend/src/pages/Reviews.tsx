import { useState } from 'react';
import { Link, useNavigate, useParams } from 'react-router-dom';
import { useGet, useMay, useSend } from '../api';
import { day, num } from '../format';
import { Card, ConfirmButton, type FieldSpec, FormPage, Loaded, Page, Row, Stat, Table, useSub } from '../ui';
import { RecordSide } from './Collab';

interface Cycle { id: number; name: string; fromDay: string; toDay: string; status: 'OPEN' | 'CLOSED'; selfReview: boolean; goalShare: number; total: number; done: number; average: number | null }
interface ReviewRow { id: number; cycleId: number; cycleName: string; personId: number; personName: string; department: string | null; reviewerUserId: number | null; reviewer: string | null; status: 'DRAFT' | 'DONE'; score: number | null;
  selfDone: boolean; goals: number; sharedAt: string | null }
interface CycleView { cycle: Cycle; reviews: ReviewRow[]; manager: boolean }
interface Goal { id: number; title: string; weight: number; target: string | null; result: string | null; score: number | null }
interface Score { criterionId: number; criterion: string; score: number | null; note: string | null }
interface Detail { review: ReviewRow; cycle: Cycle; goals: Goal[]; scores: Score[]; selfNote: string | null; summary: string | null; goalScore: number | null; criteriaScore: number | null; canEdit: boolean; canSelf: boolean; shared: boolean; mine: boolean }

const WORDS = ['', 'Yetersiz', 'Gelişmeli', 'Beklenen', 'İyi', 'Çok iyi'];
const State = ({ r }: { r: ReviewRow }) => <span className={`badge ${r.status === 'DONE' ? 'green' : 'amber'}`}>{r.status === 'DONE' ? 'Tamamlandı' : 'Sürüyor'}</span>;
const points = (v: number | null) => (v == null ? '' : `${num(v)} / 5`);

/** 1-5 puan düğmeleri; seçili olana yeniden basılınca puan kalkar. */
function Points({ value, onChange, disabled }: { value: number | null; onChange?: (v: number | null) => void; disabled?: boolean }) {
  if (!onChange) return <span className="rv-points read">{value == null ? <span className="muted">Puan yok</span> : <><b>{value}</b> {WORDS[value]}</>}</span>;
  return <span className="rv-points" role="group" aria-label="Puan">{[1, 2, 3, 4, 5].map((n) => <button key={n} type="button" title={WORDS[n]} aria-pressed={value === n} disabled={disabled} onClick={() => onChange(value === n ? null : n)}>{n}</button>)}</span>;
}

/** Performans: kendi değerlendirmelerim, değerlendireceklerim ve dönemler. */
export function Reviews() {
  const wide = useMay('performans.hepsi');
  const mine = useGet<ReviewRow[]>('/reviews/mine');
  const todo = useGet<ReviewRow[]>('/reviews/todo');
  const cycles = useGet<Cycle[]>('/reviews/cycles');
  return (
    <Page title="Performans" action={wide && <Link className="btn primary small" to="/performans/donem/yeni">Yeni dönem</Link>}>
      <div className="stack">
        <div className="grid two">
          <Card title="Benim değerlendirmelerim" sub="Puan ve yorum, değerlendiren paylaşınca görünür">
            {(mine.data ?? []).map((r) => <Row key={r.id} to={`/performans/degerlendirme/${r.id}`} title={r.cycleName} sub={[r.reviewer && `Değerlendiren ${r.reviewer}`, `${r.goals} hedef`, !r.selfDone && r.status !== 'DONE' ? 'kendi değerlendirmenizi yazın' : null].filter(Boolean).join(', ')}
              right={r.score != null ? <b>{points(r.score)}</b> : <State r={r} />} />)}
            {mine.data && !mine.data.length && <p className="muted">Adınıza açılmış değerlendirme yok.</p>}
          </Card>
          <Card title="Değerlendireceklerim" sub="Açık dönemlerde sizden değerlendirme bekleyenler">
            {(todo.data ?? []).map((r) => <Row key={r.id} to={`/performans/degerlendirme/${r.id}`} title={r.personName} sub={[r.cycleName, `${r.goals} hedef`, r.selfDone ? 'kendi değerlendirmesini yazdı' : null].filter(Boolean).join(', ')} right="›" />)}
            {todo.data && !todo.data.length && <p className="muted">Bekleyen değerlendirme yok.</p>}
          </Card>
        </div>
        <Loaded q={cycles}>{(rows) => <Table rows={rows} rowKey={(c) => c.id} to={(c) => `/performans/donem/${c.id}`} empty={wide ? 'Henüz dönem açılmamış. "Yeni dönem" ile başlayın.' : 'Size açık dönem yok.'} faded={(c) => c.status === 'CLOSED'}
          columns={[{ head: 'Dönem', cell: (c) => c.name, text: (c) => c.name }, { head: 'Başlangıç', cell: (c) => day(c.fromDay), text: (c) => c.fromDay }, { head: 'Bitiş', cell: (c) => day(c.toDay), text: (c) => c.toDay },
            { head: 'Durum', cell: (c) => <span className={`badge ${c.status === 'OPEN' ? 'blue' : 'gray'}`}>{c.status === 'OPEN' ? 'Açık' : 'Kapandı'}</span>, text: (c) => c.status },
            ...(wide ? [{ head: 'Tamamlanan', num: true, cell: (c: Cycle) => `${c.done} / ${c.total}`, text: (c: Cycle) => `${c.done}/${c.total}` }, { head: 'Ortalama', num: true, cell: (c: Cycle) => points(c.average), text: (c: Cycle) => c.average ?? '' }] : [])]}
          phone={(c) => ({ title: c.name, sub: `${day(c.fromDay)} - ${day(c.toDay)}${wide ? `, ${c.done} / ${c.total} tamamlandı` : ''}`, right: <span className={`badge ${c.status === 'OPEN' ? 'blue' : 'gray'}`}>{c.status === 'OPEN' ? 'Açık' : 'Kapandı'}</span> })} />}</Loaded>
      </div>
    </Page>
  );
}

const cycleFields: FieldSpec[] = [
  { name: 'name', label: 'Dönemin adı', required: true, hint: 'Örn. "2027 ilk yarı", "2026 yıl sonu"' },
  { name: 'fromDay', label: 'Başlangıç', type: 'date', required: true, half: true }, { name: 'toDay', label: 'Bitiş', type: 'date', required: true, half: true },
  { name: 'goalShare', label: 'Hedeflerin puandaki payı (%)', type: 'int', hint: 'Kalanı ölçütlerin payıdır. 50: yarı yarıya. 100: yalnızca hedefler.' },
  { name: 'selfReview', label: 'Çalışan kendi değerlendirmesini yazsın', type: 'check', hint: 'Çalışan hedeflerinin sonucunu ve genel görüşünü yazar; puan veremez.' },
];

export function NewCycle() {
  const navigate = useNavigate();
  const send = useSend<CycleView>('Dönem açıldı');
  return <FormPage title="Yeni değerlendirme dönemi" sub="Açılınca her çalışana bir değerlendirme doğar; değerlendiren çalışanın bölüm yöneticisidir, yoksa siz." fields={cycleFields} busy={send.isPending} onClose={() => navigate(-1)}
    initial={{ goalShare: 50, selfReview: true }} onSubmit={(v) => send.mutate({ path: '/reviews/cycles', body: { ...v, goalShare: v.goalShare ?? 50 } }, { onSuccess: (d) => navigate(`/performans/donem/${d.cycle.id}`, { replace: true }) })} />;
}

export function CyclePage() {
  const { id } = useParams();
  const navigate = useNavigate();
  const q = useGet<CycleView>(`/reviews/cycles/${id}`);
  const [sub, open] = useSub();
  const send = useSend('Kaydedildi');
  const v = q.data;
  if (!v) return <Page title="Dönem" back="/performans"><Loaded q={q}>{() => null}</Loaded></Page>;
  const c = v.cycle;
  if (sub === 'duzenle') return <FormPage title="Dönemi düzenle" fields={cycleFields} busy={send.isPending} onClose={() => open(null)} initial={c}
    onSubmit={(x) => send.mutate({ path: `/reviews/cycles/${c.id}`, method: 'PUT', body: { ...x, goalShare: x.goalShare ?? 50 } }, { onSuccess: () => open(null) })} />;
  const run = (path: string) => send.mutate({ path: `/reviews/cycles/${c.id}${path}` });
  return (
    <Page title={c.name} sub={`${day(c.fromDay)} - ${day(c.toDay)}`} back="/performans" action={<>
      <span className={`badge ${c.status === 'OPEN' ? 'blue' : 'gray'}`}>{c.status === 'OPEN' ? 'Açık' : 'Kapandı'}</span>
      {v.manager && c.status === 'OPEN' && <button className="btn small" disabled={send.isPending} onClick={() => run('/people')}>Yeni girenleri ekle</button>}
      {v.manager && <button className="btn small" onClick={() => open('duzenle')}>Düzenle</button>}
      {v.manager && (c.status === 'OPEN' ? <button className="btn small" disabled={send.isPending} onClick={() => run('/close')}>Dönemi kapat</button> : <button className="btn small" disabled={send.isPending} onClick={() => run('/reopen')}>Yeniden aç</button>)}</>}
      totals={v.manager ? [['Tamamlanan', `${c.done} / ${c.total}`], ['Ortalama', points(c.average) || '—']] : undefined}>
      <div className="stack">
        <Table rows={v.reviews} rowKey={(r) => r.id} to={(r) => `/performans/degerlendirme/${r.id}`} csv={`performans-${c.name}`} empty="Bu dönemde değerlendirme yok."
          columns={[{ head: 'Çalışan', cell: (r) => r.personName, text: (r) => r.personName, sort: (r) => r.personName }, { head: 'Bölüm', cell: (r) => r.department ?? '', text: (r) => r.department ?? '', sort: (r) => r.department ?? '' },
            { head: 'Değerlendiren', cell: (r) => r.reviewer ?? '', text: (r) => r.reviewer ?? '', sort: (r) => r.reviewer ?? '' }, { head: 'Hedef', num: true, cell: (r) => r.goals || '', text: (r) => r.goals },
            { head: 'Kendi değerlendirmesi', cell: (r) => (r.selfDone ? 'Yazdı' : ''), text: (r) => (r.selfDone ? 'Yazdı' : '') }, { head: 'Durum', cell: (r) => <State r={r} />, text: (r) => r.status, sort: (r) => r.status },
            { head: 'Puan', num: true, cell: (r) => points(r.score), text: (r) => r.score ?? '', sort: (r) => r.score ?? 0 }]}
          phone={(r) => ({ title: r.personName, sub: [r.department, r.reviewer && `değerlendiren ${r.reviewer}`].filter(Boolean).join(', '), right: r.score != null ? <b>{points(r.score)}</b> : <State r={r} /> })} />
        {v.manager && <div className="actions"><ConfirmButton className="btn danger" label="Dönemi sil" confirm="Sil" disabled={send.isPending} question={`${c.name} ve içindeki bütün değerlendirmeler silinecek. Tamamlanmış değerlendirmesi olan dönem silinmez; kapatılır.`}
          onConfirm={() => send.mutate({ path: `/reviews/cycles/${c.id}`, method: 'DELETE' }, { onSuccess: () => navigate('/performans', { replace: true }) })} /></div>}
      </div>
    </Page>
  );
}

const goalFields: FieldSpec[] = [
  { name: 'title', label: 'Hedef', required: true, hint: 'Örn. "Aylık 40 servis kaydı kapatmak", "Tahsilat süresini 30 güne indirmek"' },
  { name: 'target', label: 'Ölçüsü', half: true, hint: 'Neye bakılarak tuttu denecek' }, { name: 'weight', label: 'Ağırlık', type: 'int', half: true, hint: 'Önemli hedefe büyük sayı; hepsi 1 ise eşit sayılır' },
  { name: 'result', label: 'Sonuç', type: 'area', hint: 'Dönem sonunda ne oldu' },
];

export function ReviewPage() {
  const { id } = useParams();
  const q = useGet<Detail>(`/reviews/${id}`);
  const [sub, open] = useSub();
  const send = useSend('Kaydedildi');
  const [summary, setSummary] = useState<string | null>(null);
  const [self, setSelf] = useState<string | null>(null);
  const [results, setResults] = useState<Record<number, string>>({});
  const d = q.data;
  if (!d) return <Page title="Değerlendirme" back="/performans"><Loaded q={q}>{() => null}</Loaded></Page>;
  const r = d.review;
  const base = `/reviews/${r.id}`;
  const close = { onSuccess: () => open(null) };
  const goal = sub?.startsWith('hedef-') ? d.goals.find((g) => g.id === Number(sub.slice(6))) : undefined;
  if (sub === 'hedef') return <FormPage title="Yeni hedef" sub={r.personName} fields={goalFields.slice(0, 3)} busy={send.isPending} onClose={() => open(null)} initial={{ weight: 1 }}
    onSubmit={(v) => send.mutate({ path: `${base}/goals`, body: { ...v, weight: v.weight ?? 1 } }, close)} />;
  if (goal) return <FormPage title="Hedefi düzenle" sub={r.personName} fields={goalFields} busy={send.isPending} onClose={() => open(null)} initial={goal}
    extra={<div className="actions"><ConfirmButton className="btn danger" label="Hedefi sil" confirm="Sil" question={`"${goal.title}" hedefi silinecek.`} onConfirm={() => send.mutate({ path: `${base}/goals/${goal.id}`, method: 'DELETE' }, close)} /></div>}
    onSubmit={(v) => send.mutate({ path: `${base}/goals/${goal.id}`, method: 'PUT', body: { ...v, weight: v.weight ?? 1, score: goal.score } }, close)} />;
  const setGoal = (g: Goal, score: number | null) => send.mutate({ path: `${base}/goals/${g.id}`, method: 'PUT', body: { title: g.title, weight: g.weight, target: g.target, result: g.result, score } });
  const setScore = (s: Score, score: number | null) => send.mutate({ path: base, method: 'PUT', body: { summary: summary ?? d.summary, scores: [{ criterionId: s.criterionId, score, note: s.note }] } });
  const saveSelf = () => send.mutate({ path: `${base}/self`, method: 'PUT', body: { selfNote: self ?? d.selfNote, results: Object.entries(results).map(([g, x]) => ({ goalId: Number(g), result: x })) } }, { onSuccess: () => { setSelf(null); setResults({}); } });
  const seeScores = d.canEdit || d.shared;
  return (
    <Page title={r.personName} sub={[d.cycle.name, r.reviewer && `değerlendiren ${r.reviewer}`].filter(Boolean).join(', ')} back={`/performans/donem/${r.cycleId}`} action={<>
      <State r={r} />
      {d.canEdit && <ConfirmButton className="btn small primary" label="Tamamla ve paylaş" confirm="Tamamla ve paylaş" disabled={send.isPending}
        question={`${r.personName} puanlarını ve yorumunuzu görecek. Tamamlanan değerlendirme değişmez; gerekirse yeniden açarsınız.`} onConfirm={() => send.mutate({ path: `${base}/done` })} />}
      {d.shared && !d.mine && d.cycle.status === 'OPEN' && <button className="btn small" disabled={send.isPending} onClick={() => send.mutate({ path: `${base}/reopen` })}>Yeniden aç</button>}</>}>
      <div className="grid main">
        <div className="stack">
          {d.mine && !d.shared && <p className="who-note">Puanlar ve değerlendirenin yorumu, değerlendirme tamamlanıp sizinle paylaşılınca görünür. Hedeflerinizi şimdiden görebilir, sonuçlarını ve kendi değerlendirmenizi yazabilirsiniz.</p>}
          {seeScores && <div className="stats"><Stat label="Puan" value={r.score != null ? points(r.score) : '—'} hint={r.status === 'DONE' ? 'Tamamlandı' : 'Tamamlanınca hesaplanır'} />
            <Stat label="Hedefler" value={points(d.goalScore) || '—'} hint={`Paydaki ağırlığı %${d.cycle.goalShare}`} /><Stat label="Ölçütler" value={points(d.criteriaScore) || '—'} hint={`Paydaki ağırlığı %${100 - d.cycle.goalShare}`} /></div>}
          <Card title="Hedefler" action={d.canEdit && <button className="btn small" onClick={() => open('hedef')}>Hedef ekle</button>}>
            {d.goals.map((g) => (
              <div key={g.id} className="rv-item">
                <div className="rv-head"><div><b>{g.title}</b><small className="muted">{[g.target && `Ölçüsü: ${g.target}`, g.weight > 1 ? `ağırlık ${g.weight}` : null].filter(Boolean).join(', ')}</small></div>
                  {seeScores && <Points value={g.score} disabled={send.isPending} onChange={d.canEdit ? (v) => setGoal(g, v) : undefined} />}
                  {d.canEdit && <button className="btn small quiet" onClick={() => open(`hedef-${g.id}`)}>Düzenle</button>}</div>
                {d.canSelf ? <div className="field"><label htmlFor={`sonuc-${g.id}`}>Sonuç</label><input id={`sonuc-${g.id}`} maxLength={500} value={results[g.id] ?? g.result ?? ''} placeholder="Dönem sonunda ne oldu?" onChange={(e) => setResults({ ...results, [g.id]: e.target.value })} /></div>
                  : g.result && <p className="rv-result"><span className="muted">Sonuç:</span> {g.result}</p>}
              </div>))}
            {!d.goals.length && <p className="muted">{d.canEdit ? 'Henüz hedef yazılmamış. Dönem başında hedefleri yazın, sonunda puanlayın.' : 'Henüz hedef yazılmamış.'}</p>}
          </Card>
          {seeScores && <Card title="Ölçütler" sub="Ölçütler Ayarlar > Performans bölümünden değişir">
            {d.scores.map((s) => <div key={s.criterionId} className="rv-item"><div className="rv-head"><div><b>{s.criterion}</b></div><Points value={s.score} disabled={send.isPending} onChange={d.canEdit ? (v) => setScore(s, v) : undefined} /></div></div>)}
            {!d.scores.length && <p className="muted">Ölçüt tanımlanmamış.</p>}
          </Card>}
          {(d.cycle.selfReview || d.selfNote) && <Card title={d.mine ? 'Kendi değerlendirmem' : 'Çalışanın kendi değerlendirmesi'}>
            {d.canSelf ? <><div className="field pad"><label htmlFor="oz">Bu dönem nasıl geçti?</label><textarea id="oz" rows={5} maxLength={4000} value={self ?? d.selfNote ?? ''} onChange={(e) => setSelf(e.target.value)} placeholder="İyi gidenler, zorlandıklarınız, önümüzdeki dönem için istekleriniz" /></div>
              <div className="actions"><button className="btn primary" disabled={send.isPending || (self == null && !Object.keys(results).length)} onClick={saveSelf}>Kaydet</button></div></>
              : d.selfNote ? <p className="pad pre">{d.selfNote}</p> : <p className="muted">Henüz yazılmadı.</p>}
          </Card>}
          {seeScores && <Card title="Değerlendirenin yorumu">
            {d.canEdit ? <><div className="field pad"><label htmlFor="yorum">Yorum</label><textarea id="yorum" rows={5} maxLength={4000} value={summary ?? d.summary ?? ''} onChange={(e) => setSummary(e.target.value)} placeholder="Güçlü yanlar, gelişmesi gerekenler, önümüzdeki dönemin beklentisi" /></div>
              <div className="actions"><button className="btn primary" disabled={send.isPending || summary == null} onClick={() => send.mutate({ path: base, method: 'PUT', body: { summary, scores: [] } }, { onSuccess: () => setSummary(null) })}>Kaydet</button></div></>
              : d.summary ? <p className="pad pre">{d.summary}</p> : <p className="muted">Yorum yazılmadı.</p>}
          </Card>}
        </div>
        {!d.mine || d.canEdit ? <RecordSide entity="REVIEW" id={r.id} /> : <div />}
      </div>
    </Page>
  );
}
