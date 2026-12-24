import { type FormEvent, type ReactElement, type ReactNode, useState } from 'react';
import { Link, useNavigate, useParams, useSearchParams } from 'react-router-dom';
import { api, type Me, type Option, useDebounced, useGet, usePage, useSend } from '../api';
import { FilterBox } from '../filter';
import { moment, num } from '../format';
import { Dropdown, PickButton } from '../select';
import { Card, Facts, type FieldSpec, FormPage, Loaded, Page, Table, useSort, useSub } from '../ui';
import { RecordSide } from './Collab';

interface HelpRow { id: number; no: string; subject: string; customerId: number | null; who: string | null; typeId: number | null; typeName: string | null; priority: 'LOW' | 'NORMAL' | 'HIGH';
  status: 'OPEN' | 'WAITING' | 'SOLVED' | 'CANCELLED'; assigneeUserId: number | null; assignee: string | null; fromForm: boolean; dueAt: string | null; late: boolean; createdAt: string }
interface Message { id: number; fromCustomer: boolean; author: string; body: string; createdAt: string; mailed: boolean }
interface Detail { request: HelpRow; contactName: string | null; email: string | null; phone: string | null; token: string; firstReplyAt: string | null; closedAt: string | null; messages: Message[] }
interface Named { id: number; name: string }
interface Options { types: Named[]; users: Named[] }
interface HelpSettingsData { slaHours: number; publicForm: boolean; mail: boolean }

const STATUS: Record<string, [string, string]> = { OPEN: ['Bizde bekliyor', 'amber'], WAITING: ['Müşteri bekleniyor', 'blue'], SOLVED: ['Çözüldü', 'green'], CANCELLED: ['İptal', 'gray'] };
const PRIORITY: Record<string, string> = { LOW: 'Düşük', NORMAL: 'Normal', HIGH: 'Yüksek' };
const Badge = ({ r }: { r: HelpRow }) => <span className={`badge ${r.late ? 'red' : STATUS[r.status][1]}`}>{r.late ? 'Gecikti' : STATUS[r.status][0]}</span>;

/** Destek talepleri: müşterinin sorusu, şikâyeti, isteği. Süzgeç ve sayılar sunucuda hesaplanır. */
export function HelpRequests() {
  const [q, setQ] = useState('');
  const [f, setF] = useState('acik');
  const [who, setWho] = useState('');
  const [type, setType] = useState('');
  const sorting = useSort();
  const options = useGet<Options>('/help/options').data;
  const page = usePage<HelpRow, { counts: Record<string, number> }>('/help/page', { q: useDebounced(q), f, kim: who, type, ...sorting.params });
  const c = page.facets?.counts;
  return (
    <Page title="Destek talepleri" action={<Link className="btn primary small" to="/destek/yeni">Yeni talep</Link>} totals={[['Talep', num(page.total)], ['Bizde bekleyen', num(c?.acik ?? 0)], ['Geciken', num(c?.geciken ?? 0), (c?.geciken ?? 0) > 0]]}>
      <FilterBox q={q} onQ={setQ} placeholder="Konu, kişi, e-posta ya da talep no ara" groups={[
        { label: 'Durum', value: f, onChange: setF, options: [['acik', 'Bizde bekleyen', c?.acik], ['bekleyen', 'Müşteri bekleniyor', c?.bekleyen], ['geciken', 'Geciken', c?.geciken], ['cozulen', 'Çözülen', c?.cozulen], ['hepsi', 'Tümü']] },
        { label: 'Sorumlu', value: who, onChange: setWho, options: [['', 'Herkes'], ['ben', 'Bana atananlar']] },
        { label: 'Konu türü', value: type, onChange: setType, options: [['', 'Bütün türler'], ...(options?.types ?? []).map((t): [string, string] => [String(t.id), t.name])] }]} />
      <Loaded q={page.q}>{() => <Table rows={page.rows} rowKey={(r) => r.id} to={(r) => `/destek/${r.id}`} csv="destek-talepleri" empty="Bu seçimle talep yok." faded={(r) => r.status === 'CANCELLED'} paged={{ ...page, sort: sorting.sort, onSort: sorting.setSort }}
        columns={[{ head: 'No', cell: (r) => r.no, text: (r) => r.no, sortKey: 'no' }, { head: 'Konu', cell: (r) => <>{r.subject}{r.fromForm && <small>formdan geldi</small>}</>, text: (r) => r.subject, sortKey: 'subject' },
          { head: 'Kimden', cell: (r) => r.who ?? '', text: (r) => r.who ?? '', sortKey: 'who' }, { head: 'Tür', cell: (r) => r.typeName ?? '', text: (r) => r.typeName ?? '' },
          { head: 'Öncelik', cell: (r) => (r.priority === 'HIGH' ? <span className="badge red">Yüksek</span> : PRIORITY[r.priority]), text: (r) => PRIORITY[r.priority], sortKey: 'priority' }, { head: 'Sorumlu', cell: (r) => r.assignee ?? '', text: (r) => r.assignee ?? '', sortKey: 'assignee' },
          { head: 'Cevap hedefi', cell: (r) => (r.status === 'OPEN' && r.dueAt ? moment(r.dueAt) : ''), text: (r) => r.dueAt ?? '', sortKey: 'due' }, { head: 'Durum', cell: (r) => <Badge r={r} />, text: (r) => STATUS[r.status][0], sortKey: 'status' }]}
        phone={(r) => ({ title: r.subject, sub: [r.who, r.no, r.assignee].filter(Boolean).join(', '), right: <Badge r={r} /> })} />}</Loaded>
    </Page>
  );
}

const fieldsOf = (o: Options, customers: Option[], fresh: boolean): FieldSpec[] => [
  { name: 'subject', label: 'Konu', required: true },
  ...(fresh ? [{ name: 'body', label: 'Müşteri ne dedi?', type: 'area' as const, hint: 'Telefonda ya da yüz yüze söyleneni yazın; yazışmanın ilk iletisi olur.' }] : []),
  { name: 'customerId', label: 'Müşteri', type: 'pick', pick: customers.map((c) => ({ id: c.id, label: c.label })), hint: 'Kartı olan müşteriyse seçin; değilse adını yazın.' },
  { name: 'contactName', label: 'Talep eden kişi', half: true }, { name: 'phone', label: 'Telefon', type: 'tel', half: true }, { name: 'email', label: 'E-posta', type: 'email', half: true },
  { name: 'typeId', label: 'Konu türü', type: 'select', half: true, options: [{ value: '', label: 'Belirtilmedi' }, ...o.types.map((t) => ({ value: String(t.id), label: t.name }))] },
  { name: 'priority', label: 'Öncelik', type: 'select', half: true, options: Object.entries(PRIORITY).map(([value, label]) => ({ value, label })) },
  { name: 'assigneeUserId', label: 'Sorumlu', type: 'select', half: true, options: [{ value: '', label: 'Atanmadı' }, ...o.users.map((u) => ({ value: String(u.id), label: u.name }))] },
];
const bodyOf = (v: Record<string, any>) => ({ ...v, customerId: v.customerId ?? null, typeId: Number(v.typeId) || null, assigneeUserId: Number(v.assigneeUserId) || null });

export function NewHelp() {
  const navigate = useNavigate();
  const [params] = useSearchParams();
  const o = useGet<Options>('/help/options');
  const customers = useGet<Option[]>('/lookup/customers').data ?? [];
  const send = useSend<Detail>('Talep açıldı');
  if (!o.data) return <Page title="Yeni destek talebi" back="/destek"><Loaded q={o}>{() => null}</Loaded></Page>;
  return <FormPage title="Yeni destek talebi" fields={fieldsOf(o.data, customers, true)} busy={send.isPending} onClose={() => navigate(-1)} initial={{ customerId: Number(params.get('musteri')) || null, priority: 'NORMAL', typeId: '', assigneeUserId: '' }}
    onSubmit={(v) => send.mutate({ path: '/help', body: bodyOf(v) }, { onSuccess: (d) => navigate(`/destek/${d.request.id}`, { replace: true }) })} />;
}

export function HelpPage() {
  const { id } = useParams();
  const q = useGet<Detail>(`/help/${id}`);
  const me = useGet<Me>('/auth/me').data;
  const o = useGet<Options>('/help/options').data;
  const settings = useGet<HelpSettingsData>('/help/settings').data;
  const [sub, open] = useSub();
  const customers = useGet<Option[]>('/lookup/customers', sub === 'duzenle').data ?? [];
  const [text, setText] = useState('');
  const send = useSend('Kaydedildi');
  const d = q.data;
  if (!d || !o) return <Page title="Destek talebi" back="/destek"><Loaded q={q}>{() => null}</Loaded></Page>;
  const r = d.request;
  if (sub === 'duzenle') return <FormPage title="Talebi düzenle" sub={r.no} fields={fieldsOf(o, customers, false)} busy={send.isPending} onClose={() => open(null)}
    initial={{ subject: r.subject, customerId: r.customerId, contactName: d.contactName, phone: d.phone, email: d.email, typeId: String(r.typeId ?? ''), priority: r.priority, assigneeUserId: String(r.assigneeUserId ?? '') }}
    onSubmit={(v) => send.mutate({ path: `/help/${r.id}`, method: 'PUT', body: bodyOf(v) }, { onSuccess: () => open(null) })} />;
  const next = (['OPEN', 'WAITING', 'SOLVED', 'CANCELLED'] as const).filter((s) => s !== r.status);
  const link = `${window.location.origin}/destek-takip/${d.token}`;
  return (
    <Page title={r.subject} sub={[r.no, r.who].filter(Boolean).join(', ')} back="/destek" action={
      <PickButton title="Durum" className={`btn small status ${r.late ? 'red' : STATUS[r.status][1]}`} disabled={send.isPending} value={[r.status]} options={[{ id: r.status, label: STATUS[r.status][0] }, ...next.map((s) => ({ id: s, label: STATUS[s][0], tone: STATUS[s][1] }))]}
        onPick={(v) => v !== r.status && send.mutate({ path: `/help/${r.id}/status`, body: { status: v } })}>
        {STATUS[r.status][0]}<svg viewBox="0 0 20 20" width="16" height="16" aria-hidden="true"><path d="M5 7.5l5 5 5-5" fill="none" stroke="currentColor" strokeWidth="1.8" strokeLinecap="round" strokeLinejoin="round" /></svg></PickButton>}>
      <div className="grid main">
        <div className="stack">
          <Card title="Yazışma" sub={settings?.publicForm ? 'Cevabınızı müşteri izleme sayfasında görür' : 'Müşteriyle konuşulanlar; cevabı müşteriye siz iletirsiniz'}>
            {d.messages.map((m) => (
              <div key={m.id} className="pad" style={{ borderLeft: `3px solid ${m.fromCustomer ? 'var(--line)' : 'var(--accent)'}`, margin: '8px 12px' }}>
                <small className="muted">{m.fromCustomer ? `${m.author} (müşteri)` : m.author}, {moment(m.createdAt)}{m.mailed && ' · e-postayla da gönderildi'}</small><p className="pre" style={{ margin: '4px 0 0' }}>{m.body}</p>
              </div>))}
            {!d.messages.length && <p className="muted">Henüz ileti yok.</p>}
            {r.status !== 'CANCELLED' && <>
              <div className="field pad"><label htmlFor="cevap">Cevap</label><textarea id="cevap" rows={4} maxLength={8000} value={text} onChange={(e) => setText(e.target.value)} /></div>
              <div className="actions"><button className="btn primary" disabled={!text.trim() || send.isPending} onClick={() => send.mutate({ path: `/help/${r.id}/messages`, body: { body: text } }, { onSuccess: () => setText('') })}>Cevapla</button></div></>}
          </Card>
          <Card title="Bilgiler" action={<button className="btn small" onClick={() => open('duzenle')}>Düzenle</button>}>
            <Facts items={[['Müşteri', r.customerId ? <Link className="link-plain" to={`/musteriler/${r.customerId}`}>{r.who}</Link> : null], ['Talep eden', d.contactName], ['Telefon', d.phone && <a className="link-plain" href={`tel:${d.phone}`}>{d.phone}</a>], ['E-posta', d.email],
              ['Konu türü', r.typeName], ['Öncelik', PRIORITY[r.priority]], ['Sorumlu', r.assignee ?? 'Atanmadı'], ['Geldi', `${moment(r.createdAt)}${r.fromForm ? ', formdan' : ''}`], ['Cevap hedefi', r.status === 'OPEN' && r.dueAt && <span className={r.late ? 'form-error' : undefined}>{moment(r.dueAt)}</span>],
              ['İlk cevap', d.firstReplyAt && moment(d.firstReplyAt)], ['Kapandı', d.closedAt && moment(d.closedAt)],
              ['İzleme bağlantısı', settings?.publicForm && <button className="link-btn link-plain" onClick={() => navigator.clipboard?.writeText(link)} title="Kopyalamak için tıklayın">{link}</button>]]} />
            {me?.modules.includes('servis') && r.customerId && r.status !== 'CANCELLED' && <div className="actions"><Link className="btn quiet" to={`/servis/yeni?musteri=${r.customerId}`}>Servis kaydı aç</Link></div>}
          </Card>
        </div>
        <RecordSide entity="HELP" id={r.id} />
      </div>
    </Page>
  );
}

/** Ayarlar > Yardım masası: cevap süresi hedefi ve herkese açık form. */
export function HelpSettings({ admin }: { admin: boolean }) {
  const q = useGet<HelpSettingsData>('/help/settings');
  const send = useSend('Ayarlar kaydedildi');
  const [hours, setHours] = useState<string | null>(null);
  if (!q.data) return null;
  const s = q.data;
  const value = hours ?? String(s.slaHours);
  const form = `${window.location.origin}/destek-formu`;
  const save = (patch: Partial<HelpSettingsData>) => send.mutate({ path: '/help/settings', method: 'PUT', body: { ...s, ...patch } }, { onSuccess: () => setHours(null) });
  return (
    <Card title="Cevap süresi ve açık form" sub="Hedef süreyi geçen açık talep listede gecikmiş görünür">
      <div className="field pad"><label htmlFor="sla">Cevap süresi hedefi (saat)</label><input id="sla" inputMode="numeric" disabled={!admin} value={value} onChange={(e) => setHours(e.target.value)} />
        {hours != null && Number(hours) !== s.slaHours && Number(hours) >= 1 && Number(hours) <= 720 && <button className="btn small primary" disabled={send.isPending} onClick={() => save({ slaHours: Number(hours) })}>Kaydet</button>}</div>
      <label className="check pad"><input type="checkbox" disabled={!admin || send.isPending} checked={s.publicForm} onChange={(e) => save({ publicForm: e.target.checked })} /><span>Herkese açık destek formu
        <small>Açıkken müşterileriniz giriş yapmadan talep bırakır ve verilen bağlantıdan cevabınızı izler. Kapalıyken form ve izleme sayfaları çalışmaz.</small></span></label>
      <label className="check pad"><input type="checkbox" disabled={!admin || send.isPending} checked={s.mail} onChange={(e) => save({ mail: e.target.checked })} /><span>Cevapları e-postayla da gönder
        <small>Yazdığınız cevap, e-posta adresi olan müşteriye ayrıca e-postayla gider; formdan gelen talebe "aldık" bilgisi yollanır. Ayarlar, E-posta bölümündeki hesap kullanılır; hesap girilmemişse gönderilmez.</small></span></label>
      {s.publicForm && <p className="muted pad">Formun adresi: <a className="link-plain" href={form} target="_blank" rel="noreferrer">{form}</a>. İnternet sitenize ya da e-posta imzanıza koyabilirsiniz.</p>}
    </Card>
  );
}

// ---- Herkese açık sayfalar (giriş gerekmez)

interface PublicInfo { open: boolean; firm: string | null; types: Named[] }
interface PublicView { no: string; subject: string; status: string; createdAt: string; messages: { fromCustomer: boolean; body: string; createdAt: string }[] }
const PUBLIC_STATUS: Record<string, string> = { OPEN: 'İnceleniyor', WAITING: 'Cevaplandı, sizden haber bekleniyor', SOLVED: 'Çözüldü', CANCELLED: 'Kapatıldı' };

/** Adres /destek-formu ya da /destek-takip/<anahtar> ise oturum aranmadan bu sayfalar gösterilir. */
export function publicHelpPage(): ReactElement | null {
  const path = window.location.pathname;
  if (path === '/destek-formu') return <PublicForm />;
  if (path.startsWith('/destek-takip/')) return <PublicTrack token={path.slice('/destek-takip/'.length)} />;
  return null;
}

/** Giriş ekranının kartı; içerik form olsun olmasın aynı kutuda durur. */
function Shell({ firm, onSubmit, children }: { firm?: string | null; onSubmit?: (e: FormEvent<HTMLFormElement>) => void; children: ReactNode }) {
  return <main className="login"><form className="wide" onSubmit={onSubmit ?? ((e) => e.preventDefault())}><p className="brand" style={{ margin: 0 }}>{firm || 'Destek'}</p>{children}</form></main>;
}

function PublicForm() {
  const info = useGet<PublicInfo>('/public/help/info');
  const [done, setDone] = useState<{ no: string; token: string } | null>(null);
  const [typeId, setTypeId] = useState<number | null>(null);
  const [error, setError] = useState('');
  const [busy, setBusy] = useState(false);
  const submit = async (e: FormEvent<HTMLFormElement>) => {
    e.preventDefault();
    const f = new FormData(e.currentTarget);
    setBusy(true);
    setError('');
    try {
      setDone(await api<{ no: string; token: string }>('/public/help', 'POST', { name: f.get('name'), email: f.get('email'), phone: f.get('phone') || null, subject: f.get('subject'), body: f.get('body'), typeId, website: f.get('website') || null }));
    } catch (err) {
      setError((err as Error).message);
    }
    setBusy(false);
  };
  if (info.isPending) return <Shell><p className="hint">Yükleniyor…</p></Shell>;
  if (!info.data?.open) return <Shell><p>Destek formu şu anda kapalı. Lütfen bizi telefonla arayın.</p></Shell>;
  if (done) return (
    <Shell firm={info.data.firm}>
      <h1 style={{ margin: 0, fontSize: '1.2rem' }}>Talebiniz alındı</h1>
      <p>Talep numaranız <b>{done.no}</b>. Cevabımızı aşağıdaki bağlantıdan izleyebilir, oradan bize yazabilirsiniz. Bağlantıyı saklayın.</p>
      <a className="btn primary" href={`/destek-takip/${done.token}`}>Talebimi izle</a>
    </Shell>
  );
  return (
    <Shell firm={info.data.firm} onSubmit={submit}>
      <h1 style={{ margin: 0, fontSize: '1.2rem' }}>Destek talebi</h1>
        <div className="field"><label htmlFor="h-ad">Adınız *</label><input id="h-ad" name="name" required maxLength={120} autoComplete="name" /></div>
        <div className="field"><label htmlFor="h-eposta">E-posta *</label><input id="h-eposta" name="email" type="email" required maxLength={160} autoComplete="email" /></div>
        <div className="field"><label htmlFor="h-tel">Telefon</label><input id="h-tel" name="phone" type="tel" maxLength={40} autoComplete="tel" /></div>
        {info.data.types.length > 0 && <div className="field"><label htmlFor="h-tur">Konu türü</label><Dropdown id="h-tur" label="Konu türü" value={typeId} onChange={(v) => setTypeId(Number(v))} options={info.data.types.map((t) => ({ id: t.id, label: t.name }))} /></div>}
        <div className="field"><label htmlFor="h-konu">Konu *</label><input id="h-konu" name="subject" required maxLength={200} /></div>
        <div className="field"><label htmlFor="h-ileti">Nasıl yardımcı olabiliriz? *</label><textarea id="h-ileti" name="body" required rows={6} maxLength={8000} /></div>
        {/* Robotlara karşı: insanların görmediği alan; dolu gelirse talep açılmaz */}
        <input name="website" tabIndex={-1} autoComplete="off" aria-hidden="true" style={{ position: 'absolute', left: -9999, width: 1, height: 1, opacity: 0 }} />
        {error && <p className="form-error" role="alert">{error}</p>}
        <button className="btn primary" disabled={busy}>{busy ? 'Gönderiliyor…' : 'Gönder'}</button>
    </Shell>
  );
}

function PublicTrack({ token }: { token: string }) {
  const q = useGet<PublicView>(`/public/help/${token}`);
  const [text, setText] = useState('');
  const send = useSend('İletiniz gönderildi');
  if (q.isPending) return <Shell><p className="hint">Yükleniyor…</p></Shell>;
  if (!q.data) return <Shell><p>Talep bulunamadı. Bağlantıyı eksiksiz kopyaladığınızdan emin olun.</p></Shell>;
  const v = q.data;
  return (
    <Shell>
      <h1 style={{ margin: 0, fontSize: '1.2rem' }}>{v.subject}</h1>
      <p className="muted" style={{ margin: 0 }}>{v.no}, {moment(v.createdAt)}. Durum: <b>{PUBLIC_STATUS[v.status]}</b></p>
      {v.messages.map((m, n) => (
        <div key={n} style={{ borderLeft: `3px solid ${m.fromCustomer ? 'var(--line)' : 'var(--brand)'}`, paddingLeft: 10 }}>
          <small className="muted">{m.fromCustomer ? 'Siz' : 'Destek ekibi'}, {moment(m.createdAt)}</small><p className="pre" style={{ margin: '4px 0 0' }}>{m.body}</p>
        </div>))}
      {v.status !== 'CANCELLED' && <>
        <div className="field"><label htmlFor="h-cevap">İletiniz</label><textarea id="h-cevap" rows={4} maxLength={8000} value={text} onChange={(e) => setText(e.target.value)} /></div>
        <button type="button" className="btn primary" disabled={!text.trim() || send.isPending} onClick={() => send.mutate({ path: `/public/help/${token}/messages`, body: { body: text } }, { onSuccess: () => setText('') })}>Gönder</button></>}
    </Shell>
  );
}
