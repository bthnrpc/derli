import { type FormEvent, type ReactElement, useEffect, useState } from 'react';
import { Link, useNavigate, useParams, useSearchParams } from 'react-router-dom';
import { api, useDebounced, useGet, usePage, useSend } from '../api';
import { FilterBox } from '../filter';
import { dayOf, moment, money, today } from '../format';
import { PickButton } from '../select';
import { toast } from '../toast';
import { Card, ConfirmButton, Facts, type FieldSpec, FormPage, Loaded, Page, Row, Table, useSort, useSub } from '../ui';
import { RecordSide } from './Collab';

interface Opening { id: number; no: string; title: string; departmentId: number | null; department: string | null; headcount: number; status: 'OPEN' | 'CLOSED'; description: string | null; formOpen: boolean; formKey: string;
  ownerUserId: number | null; owner: string | null; createdAt: string; open: number; hired: number; total: number }
interface Candidate { id: number; openingId: number; openingTitle: string; name: string; phone: string | null; email: string | null; stageId: number; stage: string; status: 'OPEN' | 'HIRED' | 'REJECTED'; source: string | null;
  expectedSalary: number | null; fromForm: boolean; createdAt: string }
interface Detail { candidate: Candidate; note: string | null; rejectReason: string | null; personId: number | null; consentAt: string | null; closedAt: string | null; openingStatus: string }
interface Named { id: number; name: string }
interface Options { stages: Named[]; openings: Named[]; departments: Named[]; users: Named[] }

const STATUS: Record<string, [string, string]> = { OPEN: ['Açık', 'blue'], HIRED: ['İşe alındı', 'green'], REJECTED: ['Elendi', 'gray'] };
const Badge = ({ c }: { c: Candidate }) => <span className={`badge ${STATUS[c.status][1]}`}>{c.status === 'OPEN' ? c.stage : STATUS[c.status][0]}</span>;
const formLink = (key: string) => `${location.origin}/basvuru/${key}`;

/** Adaylar: liste ya da aşamalara göre pano. */
export function Candidates() {
  const [params, setParams] = useSearchParams();
  const board = params.get('g') === 'pano';
  const [q, setQ] = useState('');
  const [f, setF] = useState('acik');
  const [stage, setStage] = useState('');
  const [opening, setOpening] = useState(params.get('pozisyon') ?? '');
  const sorting = useSort();
  const o = useGet<Options>('/recruit/options').data;
  const page = usePage<Candidate, { counts: Record<string, number> }>('/recruit/candidates/page', { q: useDebounced(q), f, stage, openingId: opening, ...sorting.params }, { enabled: !board });
  const cards = useGet<Candidate[]>(`/recruit/candidates/board?openingId=${opening || 0}`, board);
  const send = useSend();
  const c = page.facets?.counts;
  const openings: [string, string][] = [['', 'Bütün pozisyonlar'], ...(o?.openings ?? []).map((x): [string, string] => [String(x.id), x.name])];
  return (
    <Page title="Adaylar" views={{ value: board ? 'pano' : 'liste', onChange: (v: string) => setParams(v === 'pano' ? { g: 'pano' } : {}, { replace: true }), options: [['liste', 'Liste'], ['pano', 'Pano']] }}
      action={<Link className="btn primary small" to={`/ise-alim/yeni${opening ? `?pozisyon=${opening}` : ''}`}>Yeni aday</Link>}>
      {!board && <FilterBox q={q} onQ={setQ} placeholder="Aday adı, telefon ya da e-posta ara" groups={[
        { label: 'Durum', value: f, onChange: setF, options: [['acik', 'Açık', c?.acik], ['alinan', 'İşe alınan', c?.alinan], ['elenen', 'Elenen', c?.elenen], ['hepsi', 'Tümü']] },
        { label: 'Pozisyon', value: opening, onChange: setOpening, options: openings },
        { label: 'Aşama', value: stage, onChange: setStage, options: [['', 'Bütün aşamalar'], ...(o?.stages ?? []).map((s): [string, string] => [String(s.id), s.name])] }]} />}
      {board && <FilterBox q="" onQ={() => undefined} placeholder="Panoda açık adaylar görünür" groups={[{ label: 'Pozisyon', value: opening, onChange: setOpening, options: openings }]} />}
      {!board && <Loaded q={page.q}>{() => <Table rows={page.rows} rowKey={(r) => r.id} to={(r) => `/ise-alim/aday/${r.id}`} csv="adaylar" empty="Bu seçimle aday yok." faded={(r) => r.status === 'REJECTED'} paged={{ ...page, sort: sorting.sort, onSort: sorting.setSort }}
        columns={[{ head: 'Aday', cell: (r) => r.name, text: (r) => r.name, sortKey: 'name' }, { head: 'Pozisyon', cell: (r) => r.openingTitle, text: (r) => r.openingTitle, sortKey: 'opening' },
          { head: 'Aşama', cell: (r) => <Badge c={r} />, text: (r) => (r.status === 'OPEN' ? r.stage : STATUS[r.status][0]), sortKey: 'stage' }, { head: 'Telefon', cell: (r) => r.phone ?? '', text: (r) => r.phone ?? '' },
          { head: 'Nereden', cell: (r) => r.source ?? '', text: (r) => r.source ?? '' }, { head: 'Başvuru', cell: (r) => dayOf(r.createdAt), text: (r) => r.createdAt, sortKey: 'created' }]}
        phone={(r) => ({ title: r.name, sub: [r.openingTitle, r.phone].filter(Boolean).join(', '), right: <Badge c={r} /> })} />}</Loaded>}
      {board && <Loaded q={cards}>{(rows) => (
        <div className="board" style={{ gridTemplateColumns: `repeat(${Math.max(1, o?.stages.length ?? 1)}, minmax(230px, 1fr))` }}>
          {(o?.stages ?? []).map((s, i) => {
            const items = rows.filter((x) => x.stageId === s.id);
            const next = o!.stages[i + 1];
            return (
              <section key={s.id} className="lane blue">
                <h2>{s.name}<span>{items.length}</span></h2>
                {items.slice(0, 80).map((x) => (
                  <div key={x.id} className="ticket">
                    <Link className="link-plain" to={`/ise-alim/aday/${x.id}`}><b>{x.name}</b></Link><span className="clamp">{x.openingTitle}</span>
                    <span className="ticket-foot"><small>{dayOf(x.createdAt)}{x.fromForm ? ', formdan' : ''}</small>
                      {next && <button className="link-btn link-plain" disabled={send.isPending} onClick={() => send.mutate({ path: `/recruit/candidates/${x.id}/stage`, method: 'PUT', body: { stageId: next.id } })}>{next.name} →</button>}</span>
                  </div>))}
                {!items.length && <p className="lane-empty">Aday yok</p>}
              </section>
            );
          })}
        </div>)}</Loaded>}
    </Page>
  );
}

const candidateFields = (o: Options, all: Named[]): FieldSpec[] => [
  { name: 'openingId', label: 'Pozisyon', type: 'select', required: true, options: all.map((x) => ({ value: String(x.id), label: x.name })) },
  { name: 'name', label: 'Ad soyad', required: true }, { name: 'phone', label: 'Telefon', type: 'tel', half: true }, { name: 'email', label: 'E-posta', type: 'email', half: true },
  { name: 'stageId', label: 'Aşama', type: 'select', half: true, options: o.stages.map((s) => ({ value: String(s.id), label: s.name })) },
  { name: 'source', label: 'Nereden geldi?', half: true, hint: 'Örn. ilan sitesi, tanıdık, başvuru formu' },
  { name: 'expectedSalary', label: 'Ücret beklentisi (₺)', type: 'number', half: true }, { name: 'note', label: 'Not', type: 'area', hint: 'Deneyim, görüşme notu' },
];
const candidateBody = (v: Record<string, any>) => ({ ...v, openingId: Number(v.openingId), stageId: Number(v.stageId) || null });

export function NewCandidate() {
  const navigate = useNavigate();
  const [params] = useSearchParams();
  const o = useGet<Options>('/recruit/options');
  const send = useSend<Detail>('Aday eklendi');
  if (!o.data) return <Page title="Yeni aday" back="/ise-alim"><Loaded q={o}>{() => null}</Loaded></Page>;
  if (!o.data.openings.length) return <Page title="Yeni aday" back="/ise-alim"><div className="card hint"><p>Aday eklemek için önce bir pozisyon açın.</p><Link className="btn primary" to="/ise-alim/pozisyon/yeni">Pozisyon aç</Link></div></Page>;
  return <FormPage title="Yeni aday" fields={candidateFields(o.data, o.data.openings)} busy={send.isPending} onClose={() => navigate(-1)}
    initial={{ openingId: params.get('pozisyon') ?? String(o.data.openings[0].id), stageId: String(o.data.stages[0]?.id ?? '') }}
    onSubmit={(v) => send.mutate({ path: '/recruit/candidates', body: candidateBody(v) }, { onSuccess: (d) => navigate(`/ise-alim/aday/${d.candidate.id}`, { replace: true }) })} />;
}

export function CandidatePage() {
  const { id } = useParams();
  const navigate = useNavigate();
  const q = useGet<Detail>(`/recruit/candidates/${id}`);
  const o = useGet<Options>('/recruit/options').data;
  const [sub, open] = useSub();
  const send = useSend('Kaydedildi');
  const d = q.data;
  if (!d || !o) return <Page title="Aday" back="/ise-alim"><Loaded q={q}>{() => null}</Loaded></Page>;
  const c = d.candidate;
  const close = { onSuccess: () => open(null) };
  const run = (path: string, method = 'POST', body: unknown = {}) => send.mutate({ path: `/recruit/candidates/${c.id}${path}`, method, body });
  // Kapanmış pozisyonun adayı düzenlenirken pozisyon listede kalsın
  const openings = o.openings.some((x) => x.id === c.openingId) ? o.openings : [...o.openings, { id: c.openingId, name: c.openingTitle }];
  if (sub === 'duzenle') return <FormPage title="Adayı düzenle" sub={c.name} fields={candidateFields(o, openings)} busy={send.isPending} onClose={() => open(null)}
    initial={{ ...c, openingId: String(c.openingId), stageId: String(c.stageId), note: d.note }} onSubmit={(v) => send.mutate({ path: `/recruit/candidates/${c.id}`, method: 'PUT', body: candidateBody(v) }, close)} />;
  if (sub === 'ele') return <FormPage title="Adayı ele" sub={c.name} submit="Elendi olarak kapat" busy={send.isPending} onClose={() => open(null)} fields={[{ name: 'reason', label: 'Neden', hint: 'İsteğe bağlı; yalnızca siz görürsünüz' }]}
    onSubmit={(v) => send.mutate({ path: `/recruit/candidates/${c.id}/reject`, body: v }, close)} />;
  if (sub === 'al') return <FormPage title="İşe al" sub={`${c.name}. Çalışan kartı açılır; ücret ve özlük bilgisi kartta tamamlanır.`} submit="İşe al, çalışan kartı aç" busy={send.isPending} onClose={() => open(null)}
    initial={{ startedOn: today(), title: c.openingTitle }} fields={[{ name: 'startedOn', label: 'İşe giriş günü', type: 'date', required: true, half: true }, { name: 'title', label: 'Görevi', half: true }]}
    onSubmit={(v) => send.mutate({ path: `/recruit/candidates/${c.id}/hire`, body: v }, close)} />;
  const isOpen = c.status === 'OPEN';
  return (
    <Page title={c.name} sub={c.openingTitle} back="/ise-alim" action={<>
      {isOpen ? <PickButton title="Aşama" className="btn small status blue" disabled={send.isPending} value={[c.stageId]} options={o.stages.map((s) => ({ id: s.id, label: s.name }))} onPick={(v) => run('/stage', 'PUT', { stageId: v })}>
        {c.stage}<svg viewBox="0 0 20 20" width="16" height="16" aria-hidden="true"><path d="M5 7.5l5 5 5-5" fill="none" stroke="currentColor" strokeWidth="1.8" strokeLinecap="round" strokeLinejoin="round" /></svg></PickButton>
        : <span className={`badge ${STATUS[c.status][1]}`}>{STATUS[c.status][0]}</span>}
      {isOpen && <button className="btn small" disabled={send.isPending} onClick={() => open('ele')}>Ele</button>}
      {isOpen && <button className="btn small primary" disabled={send.isPending} onClick={() => open('al')}>İşe al</button>}
      {!isOpen && !d.personId && <button className="btn small" disabled={send.isPending} onClick={() => run('/reopen')}>Yeniden aç</button>}</>}>
      <div className="grid main">
        <div className="stack">
          <Card title="Bilgiler" action={<button className="btn small" onClick={() => open('duzenle')}>Düzenle</button>}>
            <Facts items={[['Pozisyon', <Link className="link-plain" to={`/ise-alim/pozisyon/${c.openingId}`}>{c.openingTitle}</Link>], ['Telefon', c.phone && <a className="link-plain" href={`tel:${c.phone}`}>{c.phone}</a>],
              ['E-posta', c.email && <a className="link-plain" href={`mailto:${c.email}`}>{c.email}</a>], ['Nereden geldi', c.source], ['Ücret beklentisi', c.expectedSalary != null && money(c.expectedSalary)],
              ['Başvuru', moment(c.createdAt)], ['Bilgilerinin saklanmasını kabul etti', d.consentAt && moment(d.consentAt)], ['Kapandı', d.closedAt && moment(d.closedAt)], ['Elenme nedeni', d.rejectReason],
              ['Çalışan kartı', d.personId && <Link className="link-plain" to={`/calisanlar/${d.personId}`}>Kartı aç</Link>], ['Not', d.note && <span className="pre">{d.note}</span>]]} />
          </Card>
          <div className="actions"><ConfirmButton className="btn danger" label="Adayı sil" confirm="Sil" disabled={send.isPending}
            question={`${c.name} adlı adayın kaydı, notları ve dosyaları silinecek; geri alınamaz. Elenen adayın bilgisini saklamak istemiyorsanız kullanın.`}
            onConfirm={() => send.mutate({ path: `/recruit/candidates/${c.id}`, method: 'DELETE' }, { onSuccess: () => navigate('/ise-alim', { replace: true }) })} /></div>
        </div>
        <RecordSide entity="CANDIDATE" id={c.id} />
      </div>
    </Page>
  );
}

/** Pozisyonlar: az sayıda olur, liste sayfasızdır. */
export function Openings() {
  const [f, setF] = useState('acik');
  const q = useGet<Opening[]>(`/recruit/openings?f=${f}`);
  return (
    <Page title="Pozisyonlar" action={<Link className="btn primary small" to="/ise-alim/pozisyon/yeni">Yeni pozisyon</Link>}>
      <FilterBox q="" onQ={() => undefined} placeholder="Pozisyonlar" groups={[{ label: 'Durum', value: f, onChange: setF, options: [['acik', 'Açık'], ['kapali', 'Kapalı'], ['hepsi', 'Tümü']] }]} />
      <Loaded q={q}>{(rows) => <Table rows={rows} rowKey={(r) => r.id} to={(r) => `/ise-alim/pozisyon/${r.id}`} csv="pozisyonlar" empty="Bu seçimle pozisyon yok." faded={(r) => r.status === 'CLOSED'}
        columns={[{ head: 'No', cell: (r) => r.no, text: (r) => r.no }, { head: 'Pozisyon', cell: (r) => r.title, text: (r) => r.title, sort: (r) => r.title }, { head: 'Bölüm', cell: (r) => r.department ?? '', text: (r) => r.department ?? '' },
          { head: 'Aranan', num: true, cell: (r) => r.headcount, text: (r) => r.headcount }, { head: 'Açık aday', num: true, cell: (r) => r.open, text: (r) => r.open, sort: (r) => r.open }, { head: 'İşe alınan', num: true, cell: (r) => r.hired, text: (r) => r.hired },
          { head: 'Başvuru formu', cell: (r) => (r.formOpen ? <span className="badge green">Açık</span> : ''), text: (r) => (r.formOpen ? 'Açık' : '') }, { head: 'Sorumlu', cell: (r) => r.owner ?? '', text: (r) => r.owner ?? '' }]}
        phone={(r) => ({ title: r.title, sub: [r.department, `${r.open} açık aday`, r.hired ? `${r.hired} işe alındı` : null].filter(Boolean).join(', '), right: r.status === 'CLOSED' ? <span className="badge gray">Kapalı</span> : r.formOpen ? <span className="badge green">Form açık</span> : undefined })} />}</Loaded>
    </Page>
  );
}

const openingFields = (o: Options): FieldSpec[] => [
  { name: 'title', label: 'Pozisyon', required: true, hint: 'Örn. "Saha teknisyeni", "Ön muhasebe elemanı"' },
  { name: 'departmentId', label: 'Bölüm', type: 'select', half: true, options: [{ value: '', label: 'Belirtilmedi' }, ...o.departments.map((d) => ({ value: String(d.id), label: d.name }))] },
  { name: 'headcount', label: 'Kaç kişi aranıyor?', type: 'int', half: true },
  { name: 'ownerUserId', label: 'Sorumlu', type: 'select', options: o.users.map((u) => ({ value: String(u.id), label: u.name })), hint: 'Formdan başvuru gelince bu kişiye bildirim gider' },
  { name: 'description', label: 'İş tanımı', type: 'area', hint: 'Başvuru formunda adaya gösterilir' },
  { name: 'formOpen', label: 'Başvuru formu açık', type: 'check', hint: 'Bağlantıyı bilen herkes giriş yapmadan başvurabilir. Bağlantı pozisyonun sayfasında yazar.' },
];
const openingBody = (v: Record<string, any>) => ({ ...v, departmentId: Number(v.departmentId) || null, ownerUserId: Number(v.ownerUserId) || null, headcount: v.headcount ?? 1 });

export function NewOpening() {
  const navigate = useNavigate();
  const o = useGet<Options>('/recruit/options');
  const send = useSend<Opening>('Pozisyon açıldı');
  if (!o.data) return <Page title="Yeni pozisyon" back="/ise-alim/pozisyonlar"><Loaded q={o}>{() => null}</Loaded></Page>;
  return <FormPage title="Yeni pozisyon" fields={openingFields(o.data)} busy={send.isPending} onClose={() => navigate(-1)} initial={{ headcount: 1, departmentId: '', ownerUserId: '' }}
    onSubmit={(v) => send.mutate({ path: '/recruit/openings', body: openingBody(v) }, { onSuccess: (d) => navigate(`/ise-alim/pozisyon/${d.id}`, { replace: true }) })} />;
}

export function OpeningPage() {
  const { id } = useParams();
  const navigate = useNavigate();
  const q = useGet<Opening>(`/recruit/openings/${id}`);
  const o = useGet<Options>('/recruit/options').data;
  const cards = useGet<Candidate[]>(`/recruit/candidates/board?openingId=${id}`);
  const [sub, open] = useSub();
  const send = useSend('Kaydedildi');
  const p = q.data;
  if (!p || !o) return <Page title="Pozisyon" back="/ise-alim/pozisyonlar"><Loaded q={q}>{() => null}</Loaded></Page>;
  if (sub === 'duzenle') return <FormPage title="Pozisyonu düzenle" sub={p.no} fields={openingFields(o)} busy={send.isPending} onClose={() => open(null)}
    initial={{ ...p, departmentId: String(p.departmentId ?? ''), ownerUserId: String(p.ownerUserId ?? '') }} onSubmit={(v) => send.mutate({ path: `/recruit/openings/${p.id}`, method: 'PUT', body: openingBody(v) }, { onSuccess: () => open(null) })} />;
  const isOpen = p.status === 'OPEN';
  return (
    <Page title={p.title} sub={[p.no, p.department].filter(Boolean).join(', ')} back="/ise-alim/pozisyonlar" action={<>
      <span className={`badge ${isOpen ? 'blue' : 'gray'}`}>{isOpen ? 'Açık' : 'Kapalı'}</span>
      {isOpen && <Link className="btn small primary" to={`/ise-alim/yeni?pozisyon=${p.id}`}>Aday ekle</Link>}
      {isOpen ? <button className="btn small" disabled={send.isPending} onClick={() => send.mutate({ path: `/recruit/openings/${p.id}/close` })}>Pozisyonu kapat</button>
        : <button className="btn small" disabled={send.isPending} onClick={() => send.mutate({ path: `/recruit/openings/${p.id}/reopen` })}>Yeniden aç</button>}</>}>
      <div className="grid main">
        <div className="stack">
          <Card title="Bilgiler" action={<button className="btn small" onClick={() => open('duzenle')}>Düzenle</button>}>
            <Facts items={[['Aranan', `${p.headcount} kişi`], ['İşe alınan', String(p.hired)], ['Açık aday', String(p.open)], ['Toplam başvuru', String(p.total)], ['Sorumlu', p.owner], ['Açıldı', moment(p.createdAt)],
              ['İş tanımı', p.description && <span className="pre">{p.description}</span>]]} />
          </Card>
          <Card title="Başvuru formu" sub={p.formOpen ? 'Bağlantıyı bilen herkes giriş yapmadan başvurabilir' : 'Kapalı. Açmak için pozisyonu düzenleyin'}>
            {p.formOpen && <><p className="pad pre" style={{ wordBreak: 'break-all' }}>{formLink(p.formKey)}</p>
              <div className="actions"><button data-view className="btn" onClick={() => { void navigator.clipboard?.writeText(formLink(p.formKey)); toast('Bağlantı kopyalandı'); }}>Bağlantıyı kopyala</button>
                <a data-view className="btn quiet" href={formLink(p.formKey)} target="_blank" rel="noreferrer">Formu aç</a></div></>}
          </Card>
          <Card title="Adaylar" action={<Link className="btn small quiet" to={`/ise-alim?pozisyon=${p.id}`}>Tümü</Link>}>
            {(cards.data ?? []).map((c) => <Row key={c.id} to={`/ise-alim/aday/${c.id}`} title={c.name} sub={[dayOf(c.createdAt), c.fromForm ? 'formdan' : c.source].filter(Boolean).join(', ')} right={<Badge c={c} />} />)}
            {cards.data && !cards.data.length && <p className="muted">Açık aday yok.</p>}
          </Card>
          <div className="actions"><ConfirmButton className="btn danger" label="Pozisyonu sil" confirm="Sil" disabled={send.isPending} question={`${p.no} silinecek. Yalnızca hiç aday yazılmamış pozisyon silinir; diğerleri kapatılır.`}
            onConfirm={() => send.mutate({ path: `/recruit/openings/${p.id}`, method: 'DELETE' }, { onSuccess: () => navigate('/ise-alim/pozisyonlar', { replace: true }) })} /></div>
        </div>
        <RecordSide entity="OPENING" id={p.id} />
      </div>
    </Page>
  );
}

/** Ayarlar > İşe alım: başvuru formunda adaya gösterilen bilgilendirme yazısı. */
export function RecruitNotice() {
  const q = useGet<{ text: string | null }>('/recruit/notice');
  const send = useSend('Kaydedildi');
  const [text, setText] = useState<string | null>(null);
  const value = text ?? q.data?.text ?? '';
  return (
    <Card title="Başvuru formundaki bilgilendirme" sub="Adaya, bilgilerinin neden ve ne kadar süre saklanacağını anlatan yazı. Form bu yazının altındaki kutu işaretlenmeden gönderilmez.">
      <div className="field pad"><label htmlFor="ise-alim-bilgi">Yazı</label><textarea id="ise-alim-bilgi" rows={5} maxLength={4000} value={value} onChange={(e) => setText(e.target.value)}
        placeholder="Örn. Paylaştığınız bilgiler yalnızca başvurunuzun değerlendirilmesi için kullanılır ve en çok altı ay saklanır. Silinmesini istediğinizde bize yazabilirsiniz." />
        <small>Bu yazı hukuki metindir; içeriğini firmanız belirler. Boş bırakılırsa formda yalnızca onay kutusu çıkar.</small></div>
      <div className="actions"><button className="btn primary" disabled={send.isPending || text == null} onClick={() => send.mutate({ path: '/recruit/notice', method: 'PUT', body: { text: value } }, { onSuccess: () => setText(null) })}>Kaydet</button></div>
    </Card>
  );
}

/** Oturum istemeyen sayfa: pozisyonun başvuru formu. */
export function publicApplyPage(): ReactElement | null {
  const path = window.location.pathname;
  return path.startsWith('/basvuru/') ? <Apply formKey={path.slice('/basvuru/'.length)} /> : null;
}

function Apply({ formKey }: { formKey: string }) {
  const [info, setInfo] = useState<{ title: string; company: string | null; description: string | null; notice: string | null } | null>(null);
  const [error, setError] = useState('');
  const [v, setV] = useState({ name: '', email: '', phone: '', note: '', website: '' });
  const [consent, setConsent] = useState(false);
  const [busy, setBusy] = useState(false);
  const [done, setDone] = useState(false);
  const [closed, setClosed] = useState(false);
  useEffect(() => { api<typeof info>(`/public/recruit/${formKey}`).then(setInfo).catch(() => setClosed(true)); }, [formKey]);
  const submit = async (e: FormEvent) => {
    e.preventDefault();
    if (!consent) return setError('Başvurmak için onay kutusunu işaretleyin');
    setBusy(true);
    setError('');
    try {
      await api(`/public/recruit/${formKey}`, 'POST', { ...v, consent });
      setDone(true);
    } catch (err) {
      setError((err as Error).message);
    }
    setBusy(false);
  };
  const field = (name: 'name' | 'email' | 'phone', label: string, type = 'text', required = false) => (
    <div className="field"><label htmlFor={`b-${name}`}>{label}{required && ' *'}</label><input id={`b-${name}`} type={type} required={required} maxLength={160} value={v[name]} onChange={(e) => setV({ ...v, [name]: e.target.value })} /></div>);
  if (closed) return <main className="login"><div className="login-box"><h1>Başvuru formu kapalı</h1><p className="muted">Bu pozisyon için başvuru alınmıyor ya da bağlantı hatalı.</p></div></main>;
  if (!info) return <main className="login"><div className="login-box"><p className="muted">Yükleniyor…</p></div></main>;
  if (done) return <main className="login"><div className="login-box"><h1>Başvurunuz alındı</h1><p className="muted">{info.company ? `${info.company} başvurunuzu değerlendirecek.` : 'Başvurunuz değerlendirilecek.'} Teşekkür ederiz.</p></div></main>;
  return (
    <main className="login"><form className="login-box" style={{ maxWidth: 520 }} onSubmit={submit}>
      {info.company && <p className="muted" style={{ margin: 0 }}>{info.company}</p>}
      <h1>{info.title}</h1>
      {info.description && <p className="pre">{info.description}</p>}
      {field('name', 'Ad soyad', 'text', true)}{field('email', 'E-posta', 'email', true)}{field('phone', 'Telefon', 'tel')}
      <div className="field"><label htmlFor="b-note">Kendinizden söz edin</label><textarea id="b-note" rows={5} maxLength={4000} value={v.note} onChange={(e) => setV({ ...v, note: e.target.value })} placeholder="Deneyiminiz, ne zaman başlayabileceğiniz" /></div>
      {/* Robotların doldurduğu gizli alan; insan görmez */}
      <input type="text" name="website" tabIndex={-1} autoComplete="off" aria-hidden="true" style={{ position: 'absolute', left: -9999 }} value={v.website} onChange={(e) => setV({ ...v, website: e.target.value })} />
      {info.notice && <p className="muted pre" style={{ fontSize: '0.9rem' }}>{info.notice}</p>}
      <label className="check"><input type="checkbox" checked={consent} onChange={(e) => setConsent(e.target.checked)} /><span>Bilgilerimin başvurumun değerlendirilmesi amacıyla saklanmasını kabul ediyorum</span></label>
      {error && <p className="form-error" role="alert">{error}</p>}
      <button className="btn primary" disabled={busy}>{busy ? 'Gönderiliyor…' : 'Başvur'}</button>
    </form></main>
  );
}
