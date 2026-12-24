import { useState } from 'react';
import { Link, useNavigate, useParams, useSearchParams } from 'react-router-dom';
import { type Me, useDefs, useGet, useSend, may } from '../api';
import { FilterBox } from '../filter';
import { day, fold, money, parseNumber, today, dayOf } from '../format';
import { Dropdown } from '../select';
import { Card, ConfirmButton, Facts, type FieldSpec, FormPage, Loaded, Page, Row, Table, useSub } from '../ui';
import { USE, USE_HINT } from './Budgets';
import { RecordSide } from './Collab';

interface RequestRow { id: number; no: string; typeId: number; typeName: string; behavior: string; userId: number; requester: string; title: string; amount: number | null; neededOn: string | null;
  status: 'PENDING' | 'APPROVED' | 'REJECTED' | 'CANCELLED' | 'DONE'; useKind: string | null; budgetId: number | null; budgetName: string | null; createdAt: string; waitingFor: string | null; mine: boolean; canDecide: boolean }
interface Step { stepNo: number; who: string; approver: string; status: 'WAITING' | 'PENDING' | 'APPROVED' | 'REJECTED'; decidedAt: string | null; decidedBy: string | null; note: string | null }
interface RequestDetail { request: RequestRow; description: string | null; departmentName: string | null; projectId: number | null; projectName: string | null; ticketId: number | null; ticketNo: string | null;
  purchaseId: number | null; purchaseNo: string | null; budgetRemaining: number | null; steps: Step[]; canCancel: boolean; canPurchase: boolean;
  expenseTypeName: string | null; spentOn: string | null; paidOn: string | null; paidMethod: string | null; canPay: boolean }
interface Options { types: { id: number; name: string; behavior: string }[]; departments: { id: number; name: string }[]; budgets: { id: number; name: string; remaining: number }[]; projects: { id: number; name: string }[]; myDepartmentId: number | null; purchase: boolean; expenseTypes: { id: number; name: string }[] }
interface Summary { mine: number; toDecide: number; toPurchase: number }
interface Rule { stepNo: number; who: string; userId: number | null; minAmount: number }

const STATUS: Record<string, [string, string]> = { PENDING: ['Onay bekliyor', 'amber'], APPROVED: ['Onaylandı', 'green'], REJECTED: ['Reddedildi', 'red'], CANCELLED: ['İptal edildi', 'gray'], DONE: ['Alındı', 'blue'] };
const statusOf = (r: RequestRow): [string, string] => (r.status === 'APPROVED' && r.behavior === 'PURCHASE' ? ['Onaylandı, alınacak', 'green'] : r.behavior === 'EXPENSE' && r.status === 'APPROVED' ? ['Onaylandı, ödenecek', 'green']
  : r.behavior === 'EXPENSE' && r.status === 'DONE' ? ['Ödendi', 'blue'] : STATUS[r.status]);
const Status = ({ r }: { r: RequestRow }) => <span className={`badge ${statusOf(r)[1]}`}>{statusOf(r)[0]}</span>;
const WHO: Record<string, string> = { MANAGER: 'Talep edenin amiri', DEPT_HEAD: 'İlgili birimin yöneticisi', BUDGET_OWNER: 'Bütçe sahibi', USER: 'Belirli bir kişi' };
const STEP: Record<string, [string, string]> = { WAITING: ['Sırası gelmedi', 'gray'], PENDING: ['Bekliyor', 'amber'], APPROVED: ['Onayladı', 'green'], REJECTED: ['Reddetti', 'red'] };

type Scope = 'mine' | 'decide' | 'purchase' | 'all';

/** Talepler: herkes kendi talebini, onaylayan kendisine geleni, ofis hepsini görür. */
export function Requests({ me }: { me: Me }) {
  const [params, setParams] = useSearchParams();
  const office = may(me, 'talep.hepsi');
  const scope = (params.get('l') ?? 'mine') as Scope;
  const [text, setText] = useState('');
  const [state, setState] = useState('');
  const q = useGet<RequestRow[]>(`/requests?scope=${scope}`);
  const sum = useGet<Summary>('/requests/summary').data;
  const shown = (q.data ?? []).filter((r) => (!state || r.status === state) && fold(`${r.no} ${r.title} ${r.requester} ${r.typeName} ${r.budgetName ?? ''}`).includes(fold(text)));
  return (
    <Page title="Talepler" action={<Link className="btn small primary" to="/talepler/yeni">Yeni talep</Link>}>
      <FilterBox q={text} onQ={setText} placeholder="Talep no, konu, isteyen ara" groups={[
        { label: 'Liste', value: scope, onChange: (v: Scope) => setParams({ l: v }, { replace: true }), options: [['mine', 'Benim taleplerim', sum?.mine], ['decide', 'Onayımı bekleyenler', sum?.toDecide],
          ...(office && me.modules.includes('satinalma') ? [['purchase', 'Onaylandı, alınacak', sum?.toPurchase] as [Scope, string, number?]] : []), ['all', office ? 'Bütün talepler' : 'Gördüğüm bütün talepler']] },
        { label: 'Durum', value: state, onChange: setState, options: [['', 'Hepsi'], ...Object.entries(STATUS).map(([k, [l]]): [string, string] => [k, l])] }]} />
      <Loaded q={q}>{() => <Table rows={shown} rowKey={(r) => r.id} to={(r) => `/talepler/${r.id}`} faded={(r) => r.status === 'CANCELLED' || r.status === 'REJECTED'} csv="talepler"
        empty={scope === 'decide' ? 'Onayınızı bekleyen talep yok.' : scope === 'mine' ? 'Henüz talebiniz yok.' : 'Bu listede talep yok.'}
        columns={[
          { head: 'Talep', cell: (r) => <>{r.title}<small>{r.no}, {r.typeName}</small></>, text: (r) => `${r.no} ${r.title}`, sort: (r) => r.id },
          { head: 'İsteyen', cell: (r) => r.requester, text: (r) => r.requester, sort: (r) => r.requester }, { head: 'Tarih', cell: (r) => dayOf(r.createdAt), text: (r) => r.createdAt.slice(0, 10), sort: (r) => r.createdAt },
          { head: 'Bütçe', cell: (r) => r.budgetName, text: (r) => r.budgetName ?? '' }, { head: 'Tutar', num: true, cell: (r) => (r.amount != null ? money(r.amount) : '–'), text: (r) => r.amount ?? '', sort: (r) => r.amount ?? 0 },
          { head: 'Durum', cell: (r) => <><Status r={r} />{r.status === 'PENDING' && r.waitingFor && <small>{r.waitingFor}</small>}</>, text: (r) => statusOf(r)[0], sort: (r) => r.status },
        ]}
        phone={(r) => ({ title: r.title, sub: [r.no, r.requester, r.status === 'PENDING' && r.waitingFor && `${r.waitingFor} bekleniyor`].filter(Boolean).join(', '), right: <>{r.amount != null && money(r.amount)}<Status r={r} /></> })} />}</Loaded>
    </Page>
  );
}

/** Yeni talep. Satınalma talebinde (ve satınalma modülü açıkken) alınacak şeyin nereye gideceği ve hangi bütçeden düşeceği de sorulur. */
export function NewRequest() {
  const navigate = useNavigate();
  const [params] = useSearchParams();
  const q = useGet<Options>('/requests/options');
  const send = useSend<RequestDetail>('Talep gönderildi');
  const o = q.data;
  if (!o) return <Page title="Yeni talep" back="/talepler"><Loaded q={q}>{() => null}</Loaded></Page>;
  const behavior = (v: Record<string, unknown>) => o.types.find((t) => String(t.id) === String(v.typeId))?.behavior;
  const buying = (v: Record<string, unknown>) => o.purchase && behavior(v) === 'PURCHASE';
  const expense = (v: Record<string, unknown>) => behavior(v) === 'EXPENSE';
  const fields: FieldSpec[] = [
    { name: 'typeId', label: 'Ne talebi?', type: 'select', required: true, options: o.types.map((t) => ({ value: String(t.id), label: t.name })) },
    { name: 'title', label: 'Ne istiyorsunuz?', required: true, hint: 'Kısa ve açık: "Fuar için stant", "2 adet dizüstü bilgisayar"' },
    { name: 'description', label: 'Açıklama', type: 'area', hint: 'Neden gerekli, hangi özellikte, nereden alınabilir.' },
    { name: 'expenseTypeId', label: 'Masrafın türü', type: 'select', show: expense, half: true, options: o.expenseTypes.map((t) => ({ value: String(t.id), label: t.name })) },
    { name: 'spentOn', label: 'Harcama tarihi', type: 'date', show: expense, half: true },
    { name: 'amount', label: 'Tutar (₺)', type: 'number', half: true, hint: 'Satınalmada KDV hariç tahmini tutar; masrafta ödediğiniz tutar. İkisinde de zorunludur.' }, { name: 'neededOn', label: 'Ne zamana lazım?', type: 'date', half: true, show: (v) => !expense(v) },
    { name: 'useKind', label: 'Alınınca nereye gidecek?', type: 'select', show: buying, options: [{ value: '', label: 'Belli değil, alırken karar verilsin' }, ...['CONSUME', 'ASSET', 'JOB', 'STOCK'].map((k) => ({ value: k, label: `${USE[k]}: ${USE_HINT[k]}` }))] },
    ...(o.projects.length ? [{ name: 'projectId', label: 'Hangi iş için?', type: 'pick' as const, show: (v: Record<string, unknown>) => buying(v) && v.useKind === 'JOB', pick: o.projects.map((p) => ({ id: p.id, label: p.name })) }] : []),
    ...(o.departments.length ? [{ name: 'departmentId', label: 'Hangi birim için?', type: 'pick' as const, pick: o.departments.map((d) => ({ id: d.id, label: d.name })) }] : []),
    ...(o.budgets.length ? [{ name: 'budgetId', label: 'Hangi bütçeden?', type: 'pick' as const, show: (v: Record<string, unknown>) => buying(v) || (o.purchase && expense(v)), pick: o.budgets.map((b) => ({ id: b.id, label: b.name, hint: `${money(b.remaining)} kaldı` })),
      hint: 'Seçerseniz talep bütçe sahibinin de onayına gider ve onaylanınca tutar bu bütçede ayrılır.' }] : []),
  ];
  const first = o.types.length === 1 ? String(o.types[0].id) : '';
  return <FormPage title="Yeni talep" fields={fields} submit="Talebi gönder" busy={send.isPending} onClose={() => navigate(-1)}
    initial={{ typeId: first, departmentId: o.myDepartmentId, title: params.get('konu') ?? '', useKind: params.get('is') ? 'JOB' : '', projectId: Number(params.get('proje')) || null }}
    extra={<p className="muted">Talebiniz önce amirinize gider. Onaylandığında ya da reddedildiğinde bildirim alırsınız.</p>}
    onSubmit={(v) => send.mutate({ path: '/requests', body: { ...v, typeId: Number(v.typeId), useKind: v.useKind || null, departmentId: v.departmentId ?? null, projectId: v.projectId ?? null, budgetId: v.budgetId ?? null, expenseTypeId: Number(v.expenseTypeId) || null, spentOn: v.spentOn || null, neededOn: v.neededOn || null, ticketId: Number(params.get('servis')) || null } },
      { onSuccess: (r) => navigate(`/talepler/${r.request.id}`, { replace: true }) })} />;
}

export function RequestPage({ me }: { me: Me }) {
  const { id } = useParams();
  const q = useGet<RequestDetail>(`/requests/${id}`);
  const [sub, open] = useSub();
  const send = useSend('Kaydedildi');
  const methods = useDefs('PAYMENT_METHOD');
  if (!q.data) return <Page title="Talep" back="/talepler"><Loaded q={q}>{() => null}</Loaded></Page>;
  const d = q.data;
  const r = d.request;
  const close = { onSuccess: () => open(null) };
  if (sub === 'onay') return <FormPage title="Talebi onayla" sub={`${r.no} ${r.title}`} submit="Onayla" busy={send.isPending} onClose={() => open(null)} fields={[{ name: 'note', label: 'Not', type: 'area', hint: 'İsteğe bağlı. Talep edene ve sonraki onaylayana görünür.' }]}
    extra={r.budgetName && d.budgetRemaining != null && r.amount != null && <p className={d.budgetRemaining < r.amount ? 'form-error' : 'muted'}>{r.budgetName} bütçesinde {money(d.budgetRemaining)} var; bu talep onaylanırsa {money(d.budgetRemaining - r.amount)} kalır{d.budgetRemaining < r.amount ? ' (bütçe aşılıyor)' : ''}.</p>}
    onSubmit={(v) => send.mutate({ path: `/requests/${r.id}/approve`, body: v }, close)} />;
  if (sub === 'ret') return <FormPage title="Talebi reddet" sub={`${r.no} ${r.title}`} submit="Reddet" busy={send.isPending} onClose={() => open(null)} fields={[{ name: 'note', label: 'Neden reddediyorsunuz?', type: 'area', required: true, hint: 'Talep eden bu açıklamayı görür.' }]}
    onSubmit={(v) => send.mutate({ path: `/requests/${r.id}/reject`, body: v }, close)} />;
  if (sub === 'ode') return <FormPage title="Masrafı öde" sub={`${r.requester}, ${money(r.amount ?? 0)}`} submit="Öde" busy={send.isPending} onClose={() => open(null)} initial={{ date: today() }}
    fields={[{ name: 'methodId', label: 'Nereden ödendi?', type: 'select', required: true, half: true, options: methods.all.map((m) => ({ value: String(m.id), label: m.name })) }, { name: 'date', label: 'Tarih', type: 'date', required: true, half: true }]}
    extra={<p className="muted">Tutar seçilen yöntemin kasasından ya da bankasından çıkar, kazanç raporunda gider olur{r.budgetName ? ` ve ${r.budgetName} bütçesinden düşer` : ''}.</p>}
    onSubmit={(v) => send.mutate({ path: `/requests/${r.id}/pay`, body: { methodId: Number(v.methodId), date: v.date } }, close)} />;
  const over = d.budgetRemaining != null && r.amount != null && r.status === 'PENDING' && d.budgetRemaining < r.amount;
  return (
    <Page title={r.title} sub={`${r.no}, ${r.typeName}, ${r.requester}`} back="/talepler" action={<>
      <Status r={r} />
      {r.canDecide && <button className="btn small" onClick={() => open('ret')}>Reddet</button>}
      {r.canDecide && <button className="btn small primary" onClick={() => open('onay')}>Onayla</button>}
      {d.canPurchase && <Link className="btn small primary" to={`/alislar/yeni?talep=${r.id}`}>Alış gir</Link>}
      {d.canPay && <button className="btn small primary" onClick={() => open('ode')}>Öde</button>}</>}>
      <div className="grid main">
        <div className="stack">
          <Card title="Bilgiler"><Facts items={[['İsteyen', r.requester], ['Tarih', dayOf(r.createdAt)], [r.behavior === 'EXPENSE' ? 'Tutar' : 'Tahmini tutar', r.amount != null ? money(r.amount) : null], ['Masrafın türü', d.expenseTypeName], ['Harcama tarihi', d.spentOn && day(d.spentOn)], ['Ödendi', d.paidOn && `${day(d.paidOn)}, ${d.paidMethod}`], ['Ne zamana lazım', r.neededOn && day(r.neededOn)],
            ['Alınınca nereye', r.useKind && USE[r.useKind]], ['Birim', d.departmentName], ['Proje', d.projectId && (me.modules.includes('proje') ? <Link className="link-plain" to={`/projeler/${d.projectId}`}>{d.projectName}</Link> : d.projectName)],
            ['Servis kaydı', d.ticketId && (me.modules.includes('servis') ? <Link className="link-plain" to={`/servis/${d.ticketId}`}>{d.ticketNo}</Link> : d.ticketNo)],
            ['Bütçe', r.budgetName && (me.modules.includes('satinalma') ? <Link className="link-plain" to={`/butceler/${r.budgetId}`}>{r.budgetName}</Link> : r.budgetName)],
            ['Alış', d.purchaseId && (me.modules.includes('satinalma') ? <Link className="link-plain" to={`/alislar/${d.purchaseId}`}>{d.purchaseNo}</Link> : d.purchaseNo)], ['Açıklama', d.description]]} />
            {over && <p className="form-error">Bütçede {money(d.budgetRemaining!)} var, talep {money(r.amount!)}: onaylanırsa bütçe aşılır.</p>}
          </Card>
          <Card title="Onay zinciri" sub="Talep sırayla bu kişilerin onayından geçer">
            {d.steps.map((s) => <Row key={s.stepNo} title={`${s.stepNo}. ${s.approver}`} sub={[WHO[s.who], s.decidedAt && dayOf(s.decidedAt), s.decidedBy && s.decidedBy !== s.approver && `${s.decidedBy} karar verdi`, s.note].filter(Boolean).join(' · ')}
              right={<span className={`badge ${STEP[s.status][1]}`}>{STEP[s.status][0]}</span>} />)}
            {!d.steps.length && <p className="muted">Onay adımı yok.</p>}
          </Card>
          {d.canCancel && <div className="actions"><ConfirmButton className="btn danger" label="Talebi iptal et" confirm="İptal et" disabled={send.isPending}
            question={`${r.no} iptal edilecek. ${r.status === 'APPROVED' ? 'Onaylanmış talep iptal edilince bütçede ayrılan tutar serbest kalır.' : 'Onay bekleyenlere artık sorulmaz.'}`} onConfirm={() => send.mutate({ path: `/requests/${r.id}/cancel` })} /></div>}
        </div>
        <RecordSide entity="REQUEST" id={r.id} />
      </div>
    </Page>
  );
}

/** Ayarlar > Talep ve onay: her talep türünün onay zinciri. Adımlar sırayla işler; tutar sınırı olan adım yalnızca o tutar ve üstünde devreye girer. */
export function ApprovalRules({ admin, sub, onOpen }: { admin: boolean; sub: string | null; onOpen: (v: string | null) => void }) {
  const types = useDefs('REQUEST_TYPE');
  const editing = sub?.startsWith('zincir:') ? types.all.find((t) => String(t.id) === sub.slice(7)) : undefined;
  if (editing) return <RuleEditor typeId={editing.id} name={editing.name} onClose={() => onOpen(null)} />;
  return <>{types.all.filter((t) => t.active).map((t) => <RuleCard key={t.id} typeId={t.id} name={t.name} admin={admin} onEdit={() => onOpen(`zincir:${t.id}`)} />)}</>;
}

function RuleCard({ typeId, name, admin, onEdit }: { typeId: number; name: string; admin: boolean; onEdit: () => void }) {
  const q = useGet<Rule[]>(`/requests/rules/${typeId}`);
  const users = useGet<{ id: number; fullName: string }[]>('/users', admin).data ?? [];
  return (
    <Card title={`Onay zinciri: ${name}`} sub="Talep bu sırayla onaya gider" action={admin && <button className="btn small" onClick={onEdit}>Değiştir</button>}>
      {(q.data ?? []).map((r) => <Row key={r.stepNo} title={`${r.stepNo}. ${r.who === 'USER' ? users.find((u) => u.id === r.userId)?.fullName ?? WHO.USER : WHO[r.who]}`}
        sub={[r.who === 'BUDGET_OWNER' && 'Bütçe seçilmemiş talepte atlanır', r.minAmount > 0 && `${money(r.minAmount)} ve üstündeki taleplerde`].filter(Boolean).join(' · ') || undefined} />)}
      {q.data && !q.data.length && <p className="muted">Adım tanımlı değil: talep edenin amiri (yoksa yönetici) onaylar.</p>}
    </Card>
  );
}

function RuleEditor({ typeId, name, onClose }: { typeId: number; name: string; onClose: () => void }) {
  const q = useGet<Rule[]>(`/requests/rules/${typeId}`);
  const users = useGet<{ id: number; fullName: string; active: boolean }[]>('/users').data ?? [];
  const send = useSend('Onay zinciri kaydedildi');
  const [rows, setRows] = useState<{ who: string; userId: number | null; min: string }[] | null>(null);
  const list = rows ?? (q.data ?? []).map((r) => ({ who: r.who, userId: r.userId, min: r.minAmount ? String(r.minAmount) : '' }));
  const patch = (n: number, p: Partial<(typeof list)[number]>) => setRows(list.map((r, i) => (i === n ? { ...r, ...p } : r)));
  const valid = list.every((r) => r.who !== 'USER' || r.userId);
  return (
    <Page title={`Onay zinciri: ${name}`} onBack={onClose} narrow>
      <Card title="Adımlar" sub="Yukarıdan aşağıya sırayla onaylanır. Aynı kişi art arda iki adımda çıkarsa bir kez onaylar; talep edenin kendisi olan adım yöneticiye düşer.">
        {list.map((r, n) => (
          <div className="buy-line" key={n}>
            <div className="field"><label htmlFor={`w${n}`}>{n + 1}. adımı kim onaylar?</label><Dropdown id={`w${n}`} label="Kim onaylar" value={r.who} onChange={(v) => patch(n, { who: String(v) })} options={Object.entries(WHO).map(([id, label]) => ({ id, label }))} /></div>
            {r.who === 'USER' && <div className="field"><label htmlFor={`u${n}`}>Kişi *</label><Dropdown id={`u${n}`} label="Kişi" value={r.userId} onChange={(v) => patch(n, { userId: Number(v) })} options={users.filter((u) => u.active || u.id === r.userId).map((u) => ({ id: u.id, label: u.fullName }))} /></div>}
            <div className="buy-values">
              <div className="field"><label htmlFor={`m${n}`}>Hangi tutardan itibaren? (₺)</label><input id={`m${n}`} inputMode="decimal" placeholder="Her talepte" value={r.min} onChange={(e) => patch(n, { min: e.target.value })} /></div>
              <button className="btn small quiet" onClick={() => setRows(list.filter((_, i) => i !== n))}>Sil</button>
            </div>
          </div>
        ))}
        {!list.length && <p className="muted">Adım yok: talep edenin amiri (yoksa yönetici) onaylar.</p>}
        <div className="actions"><button className="btn" onClick={() => setRows([...list, { who: 'MANAGER', userId: null, min: '' }])}>Adım ekle</button></div>
      </Card>
      <p className="muted">Değişiklik yeni açılan taleplerde geçerlidir; onaydaki taleplerin zinciri değişmez.</p>
      <div className="dock"><button className="btn primary" disabled={!valid || send.isPending} onClick={() => send.mutate({ path: `/requests/rules/${typeId}`, method: 'PUT', body: list.map((r, n) => ({ stepNo: n + 1, who: r.who, userId: r.who === 'USER' ? r.userId : null, minAmount: parseNumber(r.min) ?? 0 })) }, { onSuccess: onClose })}>{send.isPending ? 'Kaydediliyor…' : 'Kaydet'}</button></div>
    </Page>
  );
}
