import { useState } from 'react';
import { Link, useNavigate, useParams } from 'react-router-dom';
import { type Me, useGet, useSend, useMay } from '../api';
import { FilterBox } from '../filter';
import { day, fold, money, today } from '../format';
import { Card, ConfirmButton, Facts, type FieldSpec, FormPage, Loaded, Page, Row, Stat, Table, useSub } from '../ui';
import { RecordSide } from './Collab';

/** Alınan şeyin nereye gittiği: alış satırında ve satınalma talebinde aynı dört seçenek kullanılır. */
export const USE: Record<string, string> = { STOCK: 'Stoğa', CONSUME: 'Birimin kullanımına', ASSET: 'Demirbaş', JOB: 'Bir iş için' };
export const USE_HINT: Record<string, string> = {
  STOCK: 'Stoğa girer; sonra satılır ya da serviste kullanılır.', CONSUME: 'Birim kullanır ve tüketir. Stoğa girmez, gider yazılır.',
  ASSET: 'Yıllarca kullanılır. Stoğa girmez, demirbaş kaydı açılır ve birine zimmetlenebilir.', JOB: 'Belli bir proje ya da servis kaydı için alınır. Stoğa girmez, o işin maliyetidir.',
};

interface Option { id: number; name: string }
export interface PurchaseOptions { departments: Option[]; budgets: Option[]; projects: Option[] }
interface Budget { id: number; name: string; fromDay: string; toDay: string; amount: number; departmentId: number | null; departmentName: string | null; projectId: number | null; projectName: string | null;
  ownerId: number | null; ownerName: string | null; note: string | null; active: boolean; spent: number; reserved: number; asked: number; remaining: number }
interface BudgetDetail { budget: Budget; spends: { purchaseId: number; purchaseNo: string; date: string; supplier: string; description: string; useKind: string; net: number }[];
  requests: { id: number; no: string; title: string; requester: string; status: string; amount: number }[] }
interface Person { id: number; name: string; active: boolean }

/** Ayrılan tutarın ne kadarının harcandığını ve onaylı taleplerle ne kadarının ayrıldığını gösteren çubuk. */
const Usage = ({ b }: { b: Budget }) => {
  const pct = (v: number) => (b.amount > 0 ? Math.min(100, Math.max(0, (v / b.amount) * 100)) : 0);
  return <span className="usage" title={`Harcanan ${money(b.spent)}, bekleyen ${money(b.reserved)}`}><i style={{ width: `${pct(b.spent)}%` }} /><i className="soft" style={{ width: `${Math.min(100 - pct(b.spent), pct(b.reserved))}%` }} /></span>;
};

/** Bütçeler: birimden bağımsız etiketlerdir ("2027 Fuarı" gibi). Her biri için ayrılan, harcanan, bekleyen ve kalan görünür. */
export function Budgets() {
  const q = useGet<Budget[]>('/budgets');
  const [text, setText] = useState('');
  const [f, setF] = useState<'acik' | 'asan' | 'kapali' | 'hepsi'>('acik');
  const edits = useMay('satinalma.butce');
  const all = q.data ?? [];
  const shown = all.filter((b) => (f === 'hepsi' || (f === 'acik' && b.active) || (f === 'kapali' && !b.active) || (f === 'asan' && b.remaining < 0)) && fold(`${b.name} ${b.departmentName ?? ''} ${b.projectName ?? ''}`).includes(fold(text)));
  const open = all.filter((b) => b.active);
  return (
    <Page title="Bütçeler" sub="Harcama ne için yapılıyor, ne kadar ayrıldı, ne kadar kaldı" action={edits && <Link className="btn small primary" to="/butceler/yeni">Yeni bütçe</Link>}>
      <div className="stats"><Stat label="Ayrılan" value={money(open.reduce((s, b) => s + b.amount, 0))} hint={`${open.length} açık bütçe`} /><Stat label="Harcanan" value={money(open.reduce((s, b) => s + b.spent, 0))} hint="KDV hariç" />
        <Stat label="Onaylanmış, alınacak" value={money(open.reduce((s, b) => s + b.reserved, 0))} /><Stat label="Aşan bütçe" value={open.filter((b) => b.remaining < 0).length} alert={open.some((b) => b.remaining < 0)} /></div>
      <FilterBox q={text} onQ={setText} placeholder="Bütçe, birim, proje ara" groups={[{ label: 'Durum', value: f, onChange: setF, options: [['acik', 'Açık'], ['asan', 'Aşanlar', all.filter((b) => b.remaining < 0).length], ['kapali', 'Kapalı'], ['hepsi', 'Hepsi']] }]} />
      <Loaded q={q}>{() => <Table rows={shown} rowKey={(b) => b.id} to={(b) => `/butceler/${b.id}`} faded={(b) => !b.active} csv="butceler" empty="Bütçe yok. Fuar, proje ya da birim için bir bütçe açın; alışlar ve talepler ona yazılır."
        columns={[
          { head: 'Bütçe', cell: (b) => <>{b.name}<small>{[b.departmentName, b.projectName].filter(Boolean).join(', ')}</small></>, text: (b) => b.name, sort: (b) => b.name },
          { head: 'Dönem', cell: (b) => `${day(b.fromDay)} - ${day(b.toDay)}`, text: (b) => `${b.fromDay} ${b.toDay}`, sort: (b) => b.toDay },
          { head: 'Kullanım', cell: (b) => <Usage b={b} /> },
          { head: 'Ayrılan', num: true, cell: (b) => money(b.amount), text: (b) => b.amount, sort: (b) => b.amount }, { head: 'Harcanan', num: true, cell: (b) => money(b.spent), text: (b) => b.spent, sort: (b) => b.spent },
          { head: 'Bekleyen', num: true, cell: (b) => (b.reserved ? money(b.reserved) : '–'), text: (b) => b.reserved, sort: (b) => b.reserved },
          { head: 'Kalan', num: true, cell: (b) => <span className={b.remaining < 0 ? 'neg' : undefined}>{money(b.remaining)}</span>, text: (b) => b.remaining, sort: (b) => b.remaining },
        ]}
        phone={(b) => ({ title: b.name, sub: <>{[b.departmentName, b.projectName, `${day(b.fromDay)} - ${day(b.toDay)}`].filter(Boolean).join(', ')}<Usage b={b} /></>, right: <><span className={b.remaining < 0 ? 'neg' : undefined}>{money(b.remaining)}</span><small>kalan</small></> })} />}</Loaded>
    </Page>
  );
}

function BudgetForm({ budget, onClose, onSaved }: { budget?: Budget; onClose: () => void; onSaved: (id: number) => void }) {
  const options = useGet<PurchaseOptions>('/purchases/options');
  const people = useGet<Person[]>('/people');
  const send = useSend<BudgetDetail>('Bütçe kaydedildi');
  if (!options.data || !people.data) return null;
  const year = today().slice(0, 4);
  const fields: FieldSpec[] = [
    { name: 'name', label: 'Bütçenin adı', required: true, hint: 'Örn. 2027 Fuarı, Pazarlama 2027, Ofis taşınması' },
    { name: 'amount', label: 'Ayrılan tutar (₺)', type: 'number', required: true, hint: 'KDV hariç. Alışlar bu tutardan KDV hariç düşer.' },
    { name: 'fromDay', label: 'Başlangıç', type: 'date', required: true, half: true }, { name: 'toDay', label: 'Bitiş', type: 'date', required: true, half: true },
    { name: 'ownerId', label: 'Bütçe sahibi', type: 'pick', pick: people.data.filter((p) => p.active || p.id === budget?.ownerId).map((p) => ({ id: p.id, label: p.name })), hint: 'Bu bütçeden istenen satınalma taleplerini onaylayan kişi. Boşsa yönetici onaylar.' },
    ...(options.data.departments.length ? [{ name: 'departmentId', label: 'Birim', type: 'pick' as const, pick: options.data.departments.map((d) => ({ id: d.id, label: d.name })), hint: 'Bütçe bir birime aitse seçin. Fuar gibi birimden bağımsız bütçede boş bırakın.' }] : []),
    ...(options.data.projects.length ? [{ name: 'projectId', label: 'Proje', type: 'pick' as const, pick: options.data.projects.map((d) => ({ id: d.id, label: d.name })), hint: 'Bütçe bir projeye aitse seçin.' }] : []),
    { name: 'note', label: 'Not', type: 'area' }, { name: 'active', label: 'Açık', type: 'check', hint: 'Kapalı bütçe yeni alışta ve talepte seçilemez; geçmişi durur.' },
  ];
  return <FormPage title={budget ? 'Bütçeyi düzenle' : 'Yeni bütçe'} sub={budget?.name} fields={fields} busy={send.isPending} onClose={onClose} initial={budget ?? { fromDay: `${year}-01-01`, toDay: `${year}-12-31`, active: true }}
    onSubmit={(v) => send.mutate({ path: budget ? `/budgets/${budget.id}` : '/budgets', method: budget ? 'PUT' : 'POST', body: { ...v, ownerId: v.ownerId ?? null, departmentId: v.departmentId ?? null, projectId: v.projectId ?? null } }, { onSuccess: (r) => onSaved(r.budget.id) })} />;
}

export function NewBudget() {
  const navigate = useNavigate();
  return <BudgetForm onClose={() => navigate('/butceler')} onSaved={(id) => navigate(`/butceler/${id}`, { replace: true })} />;
}

export function BudgetPage({ me }: { me: Me }) {
  const { id } = useParams();
  const edits = useMay('satinalma.butce');
  const navigate = useNavigate();
  const q = useGet<BudgetDetail>(`/budgets/${id}`);
  const [sub, open] = useSub();
  const send = useSend('Kaydedildi');
  if (!q.data) return <Page title="Bütçe" back="/butceler"><Loaded q={q}>{() => null}</Loaded></Page>;
  const { budget: b, spends, requests } = q.data;
  if (sub === 'duzenle') return <BudgetForm budget={b} onClose={() => open(null)} onSaved={() => open(null)} />;
  const unused = !spends.length && !requests.length && b.spent === 0;
  return (
    <Page title={b.name} sub={[b.departmentName, b.projectName, `${day(b.fromDay)} - ${day(b.toDay)}`].filter(Boolean).join(', ')} back="/butceler"
      action={<>{!b.active && <span className="badge gray">Kapalı</span>}{b.remaining < 0 && <span className="badge red">Aşıldı</span>}{edits && <button className="btn small" onClick={() => open('duzenle')}>Düzenle</button>}</>}>
      <div className="stats"><Stat label="Ayrılan" value={money(b.amount)} /><Stat label="Harcanan" value={money(b.spent)} hint="Alışlar, KDV hariç" /><Stat label="Onaylanmış, alınacak" value={money(b.reserved)} hint="Onaylı talepler" />
        <Stat label={b.remaining < 0 ? 'Aşım' : 'Kalan'} value={money(Math.abs(b.remaining))} alert={b.remaining < 0} hint={b.asked > 0 ? `${money(b.asked)} onay bekliyor` : undefined} /></div>
      <div className="grid main">
        <div className="stack">
          <Card title="Bilgiler"><Facts items={[['Bütçe sahibi', b.ownerName ?? 'Yok, yönetici onaylar'], ['Birim', b.departmentName], ['Proje', b.projectName], ['Dönem', `${day(b.fromDay)} - ${day(b.toDay)}`], ['Not', b.note]]} /></Card>
          <Card title="Bekleyen talepler" sub="Onay bekleyenler ve onaylanıp henüz alınmayanlar">
            {requests.map((r) => <Row key={r.id} to={me.modules.includes('talep') ? `/talepler/${r.id}` : undefined} title={`${r.no} ${r.title}`} sub={`${r.requester}, ${r.status === 'APPROVED' ? 'onaylandı, alınacak' : 'onay bekliyor'}`} right={money(r.amount)} />)}
            {!requests.length && <p className="muted">Bekleyen talep yok.</p>}
          </Card>
          <Card title="Harcamalar" sub="Bu bütçeye yazılan alış satırları">
            {spends.length > 0 && <Table rows={spends.map((s, n) => ({ ...s, n }))} rowKey={(s) => s.n} to={(s) => `/alislar/${s.purchaseId}`} empty="" csv="butce-harcamalari"
              columns={[{ head: 'Tarih', cell: (s) => day(s.date), text: (s) => s.date, sort: (s) => s.date }, { head: 'Ne alındı', cell: (s) => s.description, text: (s) => s.description }, { head: 'Nereye', cell: (s) => USE[s.useKind], text: (s) => USE[s.useKind] },
                { head: 'Tedarikçi', cell: (s) => s.supplier, text: (s) => s.supplier }, { head: 'Alış', cell: (s) => s.purchaseNo, text: (s) => s.purchaseNo }, { head: 'Tutar', num: true, cell: (s) => money(s.net), text: (s) => s.net, sort: (s) => s.net }]}
              phone={(s) => ({ title: s.description, sub: `${day(s.date)}, ${s.supplier}, ${USE[s.useKind]}`, right: money(s.net) })} />}
            {!spends.length && <p className="muted">Henüz harcama yok.</p>}
          </Card>
          {edits && unused && <div className="actions"><ConfirmButton className="btn danger" label="Bütçeyi sil" confirm="Sil" disabled={send.isPending} question={`${b.name} silinsin mi? Hiç kullanılmamış bütçe silinebilir.`}
            onConfirm={() => send.mutate({ path: `/budgets/${b.id}`, method: 'DELETE' }, { onSuccess: () => navigate('/butceler', { replace: true }) })} /></div>}
        </div>
        <RecordSide entity="BUDGET" id={b.id} />
      </div>
    </Page>
  );
}

interface Asset { id: number; name: string; serialNo: string | null; acquiredOn: string; cost: number; purchaseId: number | null; purchaseNo: string | null; departmentId: number | null; departmentName: string | null;
  personId: number | null; personName: string | null; status: 'ACTIVE' | 'DISPOSED'; disposedOn: string | null; note: string | null }
interface AssetDetail { asset: Asset; history: { personId: number; personName: string; givenOn: string; returnedOn: string | null }[] }

/** Demirbaşlar: yıllarca kullanılan şeyler. Alışta "demirbaş" seçilen satırdan kendiliğinden açılır; kimde ve hangi birimde olduğu tutulur. */
export function Assets() {
  const q = useGet<Asset[]>('/assets');
  const [text, setText] = useState('');
  const [f, setF] = useState<'kullanimda' | 'zimmetli' | 'bosta' | 'disi' | 'hepsi'>('kullanimda');
  const [dep, setDep] = useState('');
  const all = q.data ?? [];
  const deps = [...new Map(all.filter((a) => a.departmentId).map((a) => [String(a.departmentId), a.departmentName ?? ''])).entries()];
  const is = (a: Asset, k: string) => k === 'hepsi' || (k === 'kullanimda' && a.status === 'ACTIVE') || (k === 'zimmetli' && a.status === 'ACTIVE' && !!a.personId) || (k === 'bosta' && a.status === 'ACTIVE' && !a.personId) || (k === 'disi' && a.status === 'DISPOSED');
  const shown = all.filter((a) => is(a, f) && (!dep || String(a.departmentId) === dep) && fold(`${a.name} ${a.serialNo ?? ''} ${a.personName ?? ''} ${a.departmentName ?? ''}`).includes(fold(text)));
  const count = (k: string) => all.filter((a) => is(a, k)).length;
  return (
    <Page title="Demirbaşlar" sub="Kurumun kullandığı, satılmak için durmayan şeyler" action={<Link className="btn small primary" to="/demirbaslar/yeni">Yeni demirbaş</Link>}>
      <div className="stats"><Stat label="Kullanımda" value={count('kullanimda')} /><Stat label="Zimmetli" value={count('zimmetli')} /><Stat label="Kimsede değil" value={count('bosta')} />
        <Stat label="Alış değeri" value={money(all.filter((a) => a.status === 'ACTIVE').reduce((s, a) => s + a.cost, 0))} hint="Kullanımdakiler, KDV hariç" /></div>
      <FilterBox q={text} onQ={setText} placeholder="Ad, seri no, kişi, birim ara" groups={[
        { label: 'Durum', value: f, onChange: setF, options: [['kullanimda', 'Kullanımda', count('kullanimda')], ['zimmetli', 'Zimmetli', count('zimmetli')], ['bosta', 'Kimsede değil', count('bosta')], ['disi', 'Kullanım dışı', count('disi')], ['hepsi', 'Hepsi']] },
        deps.length > 0 && { label: 'Birim', value: dep, onChange: setDep, options: [['', 'Tüm birimler'], ...deps.map(([k, n]): [string, string] => [k, n])] }]} />
      <Loaded q={q}>{() => <Table rows={shown} rowKey={(a) => a.id} to={(a) => `/demirbaslar/${a.id}`} faded={(a) => a.status === 'DISPOSED'} csv="demirbaslar" empty="Demirbaş yok. Alış girerken satırı demirbaş olarak işaretleyin ya da elle ekleyin."
        columns={[
          { head: 'Demirbaş', cell: (a) => <>{a.name}{a.serialNo && <small>{a.serialNo}</small>}</>, text: (a) => a.name, sort: (a) => a.name },
          { head: 'Kimde', cell: (a) => a.personName ?? (a.status === 'DISPOSED' ? <span className="badge gray">Kullanım dışı</span> : '–'), text: (a) => a.personName ?? '', sort: (a) => a.personName ?? '' },
          { head: 'Birim', cell: (a) => a.departmentName, text: (a) => a.departmentName ?? '', sort: (a) => a.departmentName ?? '' },
          { head: 'Alındığı gün', cell: (a) => day(a.acquiredOn), text: (a) => a.acquiredOn, sort: (a) => a.acquiredOn },
          { head: 'Alış değeri', num: true, cell: (a) => money(a.cost), text: (a) => a.cost, sort: (a) => a.cost },
        ]}
        phone={(a) => ({ title: a.name, sub: [a.serialNo, a.personName ?? 'Kimsede değil', a.departmentName].filter(Boolean).join(', '), right: money(a.cost) })} />}</Loaded>
    </Page>
  );
}

function AssetForm({ asset, onClose, onSaved }: { asset?: Asset; onClose: () => void; onSaved: (id: number) => void }) {
  const options = useGet<PurchaseOptions>('/purchases/options');
  const send = useSend<AssetDetail>('Demirbaş kaydedildi');
  if (!options.data) return null;
  return <FormPage title={asset ? 'Demirbaşı düzenle' : 'Yeni demirbaş'} sub={asset?.name} busy={send.isPending} onClose={onClose} initial={asset ?? { acquiredOn: today(), cost: 0 }}
    fields={[{ name: 'name', label: 'Ne?', required: true, hint: 'Örn. Dizüstü bilgisayar, Toplantı masası, Matkap' }, { name: 'serialNo', label: 'Seri no ya da etiket', half: true }, { name: 'acquiredOn', label: 'Alındığı gün', type: 'date', required: true, half: true },
      { name: 'cost', label: 'Alış değeri (₺)', type: 'number', required: true, hint: 'KDV hariç. Bilinmiyorsa 0 bırakın.' },
      ...(options.data.departments.length ? [{ name: 'departmentId', label: 'Birim', type: 'pick' as const, pick: options.data.departments.map((d) => ({ id: d.id, label: d.name })) }] : []), { name: 'note', label: 'Not', type: 'area' }]}
    extra={!asset && <p className="muted">Yeni alınan demirbaşı elle eklemeyin: alış girerken satırda "Demirbaş" seçin, kayıt kendiliğinden açılır ve alışa bağlanır. Burası programdan önce alınmış olanlar içindir.</p>}
    onSubmit={(v) => send.mutate({ path: asset ? `/assets/${asset.id}` : '/assets', method: asset ? 'PUT' : 'POST', body: { ...v, departmentId: v.departmentId ?? null } }, { onSuccess: (r) => onSaved(r.asset.id) })} />;
}

export function NewAsset() {
  const navigate = useNavigate();
  return <AssetForm onClose={() => navigate('/demirbaslar')} onSaved={(id) => navigate(`/demirbaslar/${id}`, { replace: true })} />;
}

export function AssetPage() {
  const { id } = useParams();
  const q = useGet<AssetDetail>(`/assets/${id}`);
  const [sub, open] = useSub();
  const people = useGet<Person[]>('/people', sub === 'zimmet');
  const send = useSend('Kaydedildi');
  if (!q.data) return <Page title="Demirbaş" back="/demirbaslar"><Loaded q={q}>{() => null}</Loaded></Page>;
  const { asset: a, history } = q.data;
  const close = { onSuccess: () => open(null) };
  if (sub === 'duzenle') return <AssetForm asset={a} onClose={() => open(null)} onSaved={() => open(null)} />;
  if (sub === 'zimmet') return <FormPage key={people.data?.length} title="Zimmetle" sub={a.name} submit="Zimmetle" busy={send.isPending} onClose={() => open(null)} initial={{ day: today() }}
    fields={[{ name: 'personId', label: 'Kime veriliyor?', type: 'pick', required: true, pick: (people.data ?? []).filter((p) => p.active && p.id !== a.personId).map((p) => ({ id: p.id, label: p.name })) }, { name: 'day', label: 'Verildiği gün', type: 'date', required: true }]}
    extra={a.personName && <p className="muted">Demirbaş şu an {a.personName} üzerinde; başkasına verilince ondan geri alınmış sayılır.</p>}
    onSubmit={(v) => send.mutate({ path: `/assets/${a.id}/assign`, body: v }, close)} />;
  if (sub === 'iade') return <FormPage title="Geri al" sub={`${a.name}, ${a.personName}`} submit="Geri al" busy={send.isPending} onClose={() => open(null)} initial={{ day: today() }}
    fields={[{ name: 'day', label: 'Geri alındığı gün', type: 'date', required: true }]} onSubmit={(v) => send.mutate({ path: `/assets/${a.id}/return`, body: v }, close)} />;
  if (sub === 'disi') return <FormPage title="Kullanım dışı bırak" sub={a.name} submit="Kullanım dışı bırak" busy={send.isPending} onClose={() => open(null)} initial={{ day: today() }}
    fields={[{ name: 'day', label: 'Tarih', type: 'date', required: true }, { name: 'note', label: 'Neden?', hint: 'Örn. Hurdaya ayrıldı, satıldı, kayboldu' }]}
    extra={<p className="muted">Kayıt silinmez; listede "kullanım dışı" olarak kalır ve istenirse yeniden kullanıma alınır.</p>} onSubmit={(v) => send.mutate({ path: `/assets/${a.id}/dispose`, body: v }, close)} />;
  const active = a.status === 'ACTIVE';
  return (
    <Page title={a.name} sub={[a.serialNo, a.departmentName].filter(Boolean).join(', ')} back="/demirbaslar" action={<>
      {!active && <span className="badge gray">Kullanım dışı</span>}
      {active && a.personId && <button className="btn small" onClick={() => open('iade')}>Geri al</button>}
      {active && <button className="btn small primary" onClick={() => open('zimmet')}>{a.personId ? 'Başkasına ver' : 'Zimmetle'}</button>}
      <button className="btn small" onClick={() => open('duzenle')}>Düzenle</button></>}>
      <div className="grid main">
        <div className="stack">
          <Card title="Bilgiler"><Facts items={[['Kimde', a.personId ? <Link className="link-plain" to={`/calisanlar/${a.personId}`}>{a.personName}</Link> : 'Kimsede değil'], ['Birim', a.departmentName], ['Seri no ya da etiket', a.serialNo],
            ['Alındığı gün', day(a.acquiredOn)], ['Alış değeri', money(a.cost)], ['Alış', a.purchaseId && <Link className="link-plain" to={`/alislar/${a.purchaseId}`}>{a.purchaseNo}</Link>], ['Kullanım dışı', a.disposedOn && day(a.disposedOn)], ['Not', a.note]]} /></Card>
          <Card title="Zimmet geçmişi">
            {history.map((h, n) => <Row key={n} to={`/calisanlar/${h.personId}`} title={h.personName} sub={`${day(h.givenOn)} - ${h.returnedOn ? day(h.returnedOn) : 'sürüyor'}`} right={h.returnedOn ? '›' : <span className="badge green">Onda</span>} />)}
            {!history.length && <p className="muted">Henüz kimseye verilmedi.</p>}
          </Card>
          <div className="actions">{active ? !a.personId && <button className="btn danger" onClick={() => open('disi')}>Kullanım dışı bırak</button>
            : <ConfirmButton className="btn" label="Yeniden kullanıma al" confirm="Kullanıma al" question={`${a.name} yeniden kullanıma alınsın mı?`} disabled={send.isPending} onConfirm={() => send.mutate({ path: `/assets/${a.id}/restore` })} />}</div>
        </div>
        <RecordSide entity="ASSET" id={a.id} />
      </div>
    </Page>
  );
}
