import { useEffect, useState } from 'react';
import { Link, useNavigate, useParams, useSearchParams } from 'react-router-dom';
import { type Me, type ProductOption, useDebounced, useGet, useMay, usePage, useSend } from '../api';
import { FilterBox } from '../filter';
import { day, duration, editNumber, money, num, parseNumber, today } from '../format';
import { Dropdown } from '../select';
import { Card, Chips, ConfirmButton, Facts, type FieldSpec, FormPage, Loaded, Page, Picker, Row, Stat, Table, useSort, useSub } from '../ui';
import { RecordSide } from './Collab';

type Status = 'DRAFT' | 'STARTED' | 'DONE' | 'CANCELLED';
interface Order { id: number; no: string; bomId: number; bomName: string; productId: number; productName: string; unit: string; qty: number; doneQty: number | null; status: Status; plannedOn: string | null; doneOn: string | null;
  unitCost: number | null; note: string | null; createdBy: string | null }
interface Need { productId: number; name: string; unit: string; need: number; available: number; missing: number; tracked: boolean; used: number | null; cost: number | null }
type StepStatus = 'WAIT' | 'RUN' | 'PAUSE' | 'DONE';
interface Step { id: number; orderId: number; orderNo: string; productName: string; qty: number; unit: string; plannedOn: string | null; sort: number; name: string; workCenterId: number | null; workCenter: string | null; plannedMin: number;
  status: StepStatus; startedAt: string | null; spentMin: number; doneAt: string | null; worker: string | null; ready: boolean }
interface Detail { order: Order; needs: Need[]; estimate: number | null; steps: Step[]; scrapQty: number; laborCost: number | null; spentMin: number }
interface BomStep { id?: number; name: string; workCenterId: number | null; workCenter?: string | null; minutes: number }
interface Center { id: number; name: string; hourlyCost: number | null; active: boolean; waiting: number }
interface Shortage { productId: number; name: string; unit: string; need: number; stock: number; coming: number; missing: number; orders: string }
interface BoardCard { id: number; no: string; productName: string; qty: number; unit: string; status: Status; plannedOn: string | null; doneOn: string | null; ready: boolean; steps: number; stepsDone: number; late: boolean }
interface BomLine { productId: number; name: string; unit: string; qty: number; stockQty: number; avgCost: number | null; tracked: boolean }
interface Bom { id: number; productId: number; productName: string; unit: string; name: string; outputQty: number; extraCost: number | null; note: string | null; active: boolean; unitCost: number | null; orders: number; lines: BomLine[]; steps: BomStep[]; makeable: number | null }

const STATUS: Record<Status, [string, string]> = { DRAFT: ['Taslak', 'gray'], STARTED: ['Üretimde', 'blue'], DONE: ['Tamamlandı', 'green'], CANCELLED: ['İptal', 'gray'] };
const StatusBadge = ({ s }: { s: Status }) => <span className={`badge ${STATUS[s][1]}`}>{STATUS[s][0]}</span>;
const STEP: Record<StepStatus, [string, string]> = { WAIT: ['Bekliyor', 'gray'], RUN: ['Çalışıyor', 'blue'], PAUSE: ['Durdu', 'amber'], DONE: ['Bitti', 'green'] };
const mins = (v: number) => duration(Math.round(v));

/** Üretim emirleri: liste sunucuda süzülür ve sayfalıdır. */
export function ProductionOrders() {
  const [q, setQ] = useState('');
  const [f, setF] = useState('acik');
  const [params, setParams] = useSearchParams();
  const board = params.get('g') === 'pano';
  const sorting = useSort();
  const page = usePage<Order, { counts: Record<string, number> }>('/production/page', { q: useDebounced(q), f, ...sorting.params }, { enabled: !board });
  const cards = useGet<BoardCard[]>('/production/board', board, 30_000);
  const c = page.facets?.counts;
  if (board) return (
    <Page title="Üretim" views={{ value: 'pano', onChange: (v: string) => setParams(v === 'pano' ? { g: 'pano' } : {}, { replace: true }), options: [['liste', 'Liste'], ['pano', 'Pano']] }}
      action={<Link className="btn primary small" to="/uretim/yeni">Yeni üretim emri</Link>}>
      <Loaded q={cards}>{(rows) => (
        <div className="board" style={{ gridTemplateColumns: 'repeat(3, minmax(250px, 1fr))' }}>
          {([['DRAFT', 'Bekleyen', 'amber'], ['STARTED', 'Üretimde', 'blue'], ['DONE', 'Son 7 günde tamamlanan', 'green']] as const).map(([st, label, tone]) => {
            const items = rows.filter((x) => x.status === st);
            return (
              <section key={st} className={`lane ${tone}`}>
                <h2>{label}<span>{items.length}</span></h2>
                {items.map((x) => (
                  <Link key={x.id} to={`/uretim/${x.id}`} className="ticket">
                    <b>{x.productName}</b><span className="clamp">{num(x.qty)} {x.unit}, {x.no}</span>
                    {x.steps > 0 && <span className="mo-bar"><i style={{ width: `${Math.round((x.stepsDone / x.steps) * 100)}%` }} /></span>}
                    <span className="ticket-foot"><small className={x.late ? 'neg' : undefined}>{st === 'DONE' ? (x.doneOn ? day(x.doneOn) : '') : x.plannedOn ? `${day(x.plannedOn)}${x.late ? ', gecikti' : ''}` : 'Günü yok'}{x.steps > 0 ? `, ${x.stepsDone} / ${x.steps} adım` : ''}</small>
                      {st !== 'DONE' && <span className={`badge ${x.ready ? 'green' : 'red'}`}>{x.ready ? 'Malzeme hazır' : 'Malzeme eksik'}</span>}</span>
                  </Link>))}
                {!items.length && <p className="lane-empty">Emir yok</p>}
              </section>
            );
          })}
        </div>)}</Loaded>
    </Page>
  );
  return (
    <Page title="Üretim" views={{ value: 'liste', onChange: (v: string) => setParams(v === 'pano' ? { g: 'pano' } : {}, { replace: true }), options: [['liste', 'Liste'], ['pano', 'Pano']] }}
      action={<Link className="btn primary small" to="/uretim/yeni">Yeni üretim emri</Link>} totals={[['Emir', num(page.total)]]}>
      <FilterBox q={q} onQ={setQ} placeholder="Emir no ya da ürün ara" groups={[{ label: 'Durum', value: f, onChange: setF, options: [['acik', 'Açık emirler', c?.acik], ['tamam', 'Tamamlanan', c?.tamam], ['iptal', 'İptal'], ['hepsi', 'Tümü']] }]} />
      <Loaded q={page.q}>{() => <Table rows={page.rows} rowKey={(o) => o.id} to={(o) => `/uretim/${o.id}`} csv="uretim-emirleri" empty="Bu seçimle üretim emri yok." faded={(o) => o.status === 'CANCELLED'} paged={{ ...page, sort: sorting.sort, onSort: sorting.setSort }}
        columns={[{ head: 'No', cell: (o) => o.no, text: (o) => o.no, sortKey: 'no' }, { head: 'Ürün', cell: (o) => o.productName, text: (o) => o.productName, sortKey: 'product' },
          { head: 'Adet', num: true, cell: (o) => `${num(o.doneQty ?? o.qty)} ${o.unit}`, text: (o) => o.doneQty ?? o.qty, sortKey: 'qty' }, { head: 'Planlanan', cell: (o) => (o.plannedOn ? day(o.plannedOn) : ''), text: (o) => o.plannedOn ?? '', sortKey: 'planned' },
          { head: 'Tamamlandı', cell: (o) => (o.doneOn ? day(o.doneOn) : ''), text: (o) => o.doneOn ?? '' }, { head: 'Birim maliyet', num: true, cell: (o) => (o.unitCost != null ? money(o.unitCost) : ''), text: (o) => o.unitCost ?? '' },
          { head: 'Durum', cell: (o) => <StatusBadge s={o.status} />, text: (o) => STATUS[o.status][0], sortKey: 'status' }]}
        phone={(o) => ({ title: o.productName, sub: `${o.no}, ${num(o.doneQty ?? o.qty)} ${o.unit}`, right: <StatusBadge s={o.status} /> })} />}</Loaded>
    </Page>
  );
}

export function NewProduction() {
  const navigate = useNavigate();
  const [params] = useSearchParams();
  const boms = useGet<Bom[]>('/production/boms');
  const send = useSend<Detail>('Üretim emri açıldı');
  if (!boms.data) return <Page title="Yeni üretim emri" back="/uretim"><Loaded q={boms}>{() => null}</Loaded></Page>;
  const active = boms.data.filter((b) => b.active);
  if (!active.length) return <Page title="Yeni üretim emri" back="/uretim" narrow><Card><p className="pad">Üretim emri bir reçeteden açılır. Önce ürünün hangi malzemelerden yapıldığını yazın.</p><div className="actions"><Link className="btn primary" to="/receteler/yeni">Reçete ekle</Link></div></Card></Page>;
  return <FormPage title="Yeni üretim emri" busy={send.isPending} onClose={() => navigate(-1)} initial={{ bomId: params.get('recete') ?? String(active[0].id), qty: 1 }}
    fields={[{ name: 'bomId', label: 'Ne üretilecek?', type: 'select', required: true, options: active.map((b) => ({ value: String(b.id), label: b.name === b.productName ? b.name : `${b.productName} (${b.name})` })) },
      { name: 'qty', label: 'Kaç adet?', type: 'number', required: true, half: true }, { name: 'plannedOn', label: 'Ne zaman üretilecek?', type: 'date', half: true }, { name: 'note', label: 'Not', type: 'area' }]}
    onSubmit={(v) => send.mutate({ path: '/production', body: { ...v, bomId: Number(v.bomId), plannedOn: v.plannedOn || null } }, { onSuccess: (d) => navigate(`/uretim/${d.order.id}`, { replace: true }) })} />;
}

export function ProductionPage() {
  const { id } = useParams();
  const q = useGet<Detail>(`/production/${id}`);
  const [sub, open] = useSub();
  const send = useSend('Kaydedildi');
  const d = q.data;
  if (!d) return <Page title="Üretim emri" back="/uretim"><Loaded q={q}>{() => null}</Loaded></Page>;
  const o = d.order;
  const close = { onSuccess: () => open(null) };
  const run = (path: string, body: unknown = {}) => send.mutate({ path: `/production/${o.id}/${path}`, body }, close);
  const openOrder = o.status === 'DRAFT' || o.status === 'STARTED';
  const short = d.needs.filter((n) => n.missing > 0);
  if (sub === 'duzenle') return <FormPage title="Emri düzenle" sub={`${o.no}, ${o.productName}`} busy={send.isPending} onClose={() => open(null)} initial={o}
    fields={[{ name: 'qty', label: 'Kaç adet?', type: 'number', required: true, half: true }, { name: 'plannedOn', label: 'Ne zaman üretilecek?', type: 'date', half: true }, { name: 'note', label: 'Not', type: 'area' }]}
    onSubmit={(v) => send.mutate({ path: `/production/${o.id}`, method: 'PUT', body: { ...v, bomId: o.bomId, plannedOn: v.plannedOn || null } }, close)} />;
  if (sub === 'tamamla') return <FormPage title="Üretimi tamamla" sub={`${o.no}, ${o.productName}`} submit="Tamamla ve stoğa al" busy={send.isPending} onClose={() => open(null)} initial={{ qty: o.qty }}
    fields={[{ name: 'qty', label: `Kaç ${o.unit} sağlam çıktı?`, type: 'number', required: true, half: true, hint: 'Stoğa bu kadar girer.' },
      { name: 'scrap', label: `Fire (${o.unit})`, type: 'number', half: true, hint: 'Bozuk çıkan. Malzemesi harcanmış sayılır, maliyeti sağlam ürünlere dağılır.' },
      ...d.needs.filter((n) => n.tracked).map((n, i): FieldSpec => ({ name: `use${n.productId}`, label: `${n.name} (${n.unit})`, type: 'number', half: true, section: i === 0 ? 'Gerçekte kullanılan malzeme (isteğe bağlı)' : undefined,
        hint: i === 0 ? 'Boş bırakılan malzeme reçeteden hesaplanır.' : undefined }))]}
    extra={short.length > 0 && <p className="form-error">Stokta yetmeyen malzeme var: {short.map((n) => `${n.name} (${num(n.missing)} ${n.unit} eksik)`).join(', ')}. Eksik tamamlanmadan üretim tamamlanamaz.</p>}
    onSubmit={(v) => run('done', { qty: v.qty, scrap: v.scrap ?? 0, uses: d.needs.filter((n) => v[`use${n.productId}`] != null).map((n) => ({ productId: n.productId, qty: v[`use${n.productId}`] })) })} />;
  const stepRun = (s: Step, what: string) => send.mutate({ path: `/production/steps/${s.id}/${what}` });
  return (
    <Page title={o.no} sub={`${o.productName}, ${num(o.doneQty ?? o.qty)} ${o.unit}`} back="/uretim" action={<>
      <StatusBadge s={o.status} />
      {openOrder && <button className="btn small" onClick={() => open('duzenle')}>Düzenle</button>}
      {o.status === 'DRAFT' && <button className="btn small" disabled={send.isPending} onClick={() => run('start')}>Üretime başla</button>}
      {openOrder && <button className="btn small primary" onClick={() => open('tamamla')}>Tamamla</button>}</>}>
      <div className="grid main">
        <div className="stack">
          <Card title="Malzemeler" sub={o.status === 'DONE' ? 'Bu üretimde kullanılan' : short.length ? `${short.length} malzeme stokta yetmiyor` : 'Hepsi stokta var'}>
            <Table rows={d.needs} rowKey={(n) => n.productId} empty="Reçetede malzeme yok."
              columns={[{ head: 'Malzeme', cell: (n) => <Link className="link-plain" to={`/stok/${n.productId}`}>{n.name}</Link>, text: (n) => n.name },
                { head: o.status === 'DONE' ? 'Kullanılan' : 'Gereken', num: true, cell: (n) => `${num(n.used ?? n.need)} ${n.unit}`, text: (n) => n.used ?? n.need },
                ...(o.status === 'DONE' ? (d.needs.some((n) => n.cost != null) ? [{ head: 'Maliyet', num: true, cell: (n: Need) => (n.cost != null && n.used != null ? money(n.cost * n.used) : ''), text: (n: Need) => (n.cost ?? 0) * (n.used ?? 0) }] : [])
                  : [{ head: 'Stokta', num: true, cell: (n: Need) => (n.tracked ? num(n.available) : '–'), text: (n: Need) => n.available }, { head: 'Eksik', num: true, cell: (n: Need) => (n.missing > 0 ? <b className="neg">{num(n.missing)}</b> : '–'), text: (n: Need) => n.missing }])]}
              phone={(n) => ({ title: n.name, sub: o.status === 'DONE' ? undefined : n.tracked ? `Stokta ${num(n.available)} ${n.unit}` : 'Hizmet', right: <>{num(n.used ?? n.need)} {n.unit}{n.missing > 0 && o.status !== 'DONE' && <span className="badge red">Eksik</span>}</> })} />
          </Card>
          {d.steps.length > 0 && <Card title="Adımlar" sub={`${d.steps.filter((x) => x.status === 'DONE').length} / ${d.steps.length} bitti, toplam ${mins(d.spentMin)}`} action={openOrder && <Link className="btn small quiet" to="/uretim/atolye">Atölye ekranı</Link>}>
            {d.steps.map((x) => (
              <div key={x.id} className="mo-step">
                <div><b>{x.name}</b><small className="muted">{[x.workCenter, `plan ${mins(x.plannedMin)}`, x.spentMin > 0 ? `geçen ${mins(x.spentMin)}` : null, x.worker].filter(Boolean).join(', ')}</small></div>
                <span className={`badge ${STEP[x.status][1]}`}>{STEP[x.status][0]}</span>
                {openOrder && <span className="mo-acts">
                  {(x.status === 'WAIT' || x.status === 'PAUSE') && <button className="btn small" disabled={send.isPending} onClick={() => stepRun(x, 'start')}>{x.status === 'PAUSE' ? 'Sürdür' : 'Başla'}</button>}
                  {x.status === 'RUN' && <button className="btn small" disabled={send.isPending} onClick={() => stepRun(x, 'pause')}>Duraklat</button>}
                  {x.status !== 'DONE' && <button className="btn small primary" disabled={send.isPending} onClick={() => stepRun(x, 'done')}>Bitir</button>}
                  {x.status === 'DONE' && <button className="btn small quiet" disabled={send.isPending} onClick={() => stepRun(x, 'reopen')}>Geri aç</button>}</span>}
              </div>))}
          </Card>}
          <Card title="Bilgiler">
            <Row to={`/stok/${o.productId}`} title={o.productName} sub="Üretilen ürünün kartını aç" right="›" />
            <Facts items={[['Reçete', <Link key="r" className="link-plain" to={`/receteler/${o.bomId}`}>{o.bomName}</Link>], ['Planlanan adet', `${num(o.qty)} ${o.unit}`], ['Üretilen', o.doneQty != null && `${num(o.doneQty)} ${o.unit}`], ['Planlanan gün', o.plannedOn && day(o.plannedOn)],
              ['Tamamlandı', o.doneOn && day(o.doneOn)], ['Birim maliyet', o.unitCost != null ? money(o.unitCost) : d.estimate != null && openOrder && `${money(d.estimate)} (tahmini)`], ['Toplam maliyet', o.unitCost != null && o.doneQty != null && money(o.unitCost * o.doneQty)],
              ['Fire', d.scrapQty > 0 && `${num(d.scrapQty)} ${o.unit}`], ['Çalışma süresi', d.spentMin > 0 && mins(d.spentMin)], ['İşçilik (bilgi)', d.laborCost != null && d.laborCost > 0 && `${money(d.laborCost)}, stok maliyetine girmez`],
              ['Açan', o.createdBy], ['Not', o.note]]} />
          </Card>
          {o.status === 'DONE' && <div className="actions"><ConfirmButton className="btn danger" label="Üretimi geri al" confirm="Geri al" disabled={send.isPending}
            question={`${num(o.doneQty ?? 0)} ${o.unit} ${o.productName} stoktan çıkarılacak, kullanılan malzemeler stoğa geri dönecek. Üretilen ürün satıldıysa ya da kullanıldıysa geri alınamaz.`} onConfirm={() => run('undo')} /></div>}
          {openOrder && <div className="actions"><ConfirmButton className="btn danger" label="Emri iptal et" confirm="İptal et" disabled={send.isPending} question={`${o.no} iptal edilecek. Stok değişmez.`} onConfirm={() => run('cancel')} /></div>}
        </div>
        <RecordSide entity="MO" id={o.id} />
      </div>
    </Page>
  );
}

/** Reçeteler: bir ürünün hangi malzemelerden yapıldığı. */
export function Boms() {
  const q = useGet<Bom[]>('/production/boms');
  return (
    <Page title="Reçeteler" action={<Link className="btn primary small" to="/receteler/yeni">Yeni reçete</Link>}>
      <Loaded q={q}>{(rows) => <Table rows={rows} rowKey={(b) => b.id} to={(b) => `/receteler/${b.id}`} faded={(b) => !b.active} csv="receteler" empty="Reçete yok. Ürünün hangi malzemelerden yapıldığını yazarak başlayın."
        columns={[{ head: 'Reçete', cell: (b) => b.name, text: (b) => b.name, sort: (b) => b.name }, { head: 'Üretilen ürün', cell: (b) => b.productName, text: (b) => b.productName, sort: (b) => b.productName },
          { head: 'Bir üretimde', num: true, cell: (b) => `${num(b.outputQty)} ${b.unit}`, text: (b) => b.outputQty }, { head: 'Malzeme', num: true, cell: (b) => num(b.lines.length), text: (b) => b.lines.length },
          ...(rows.some((b) => b.unitCost != null) ? [{ head: 'Birim maliyet', num: true, cell: (b: Bom) => money(b.unitCost ?? 0), text: (b: Bom) => b.unitCost ?? 0, sort: (b: Bom) => b.unitCost ?? 0 }] : []),
          { head: 'Üretim', num: true, cell: (b) => num(b.orders), text: (b) => b.orders }]}
        phone={(b) => ({ title: b.name, sub: `${b.lines.length} malzeme${b.active ? '' : ', kullanımda değil'}`, right: b.unitCost != null ? money(b.unitCost) : undefined })} />}</Loaded>
    </Page>
  );
}

interface FormLine { key: number; productId: number | null; qty: string }
let seq = 0;

/** Yeni reçete ve reçeteyi düzenleme. Birim maliyet malzemelerin bugünkü ortalama maliyetinden hesaplanır. */
export function BomForm() {
  const { id } = useParams();
  const navigate = useNavigate();
  const existing = useGet<Bom>(`/production/boms/${id}`, !!id);
  const products = useGet<ProductOption[]>('/lookup/products').data ?? [];
  const [productId, setProduct] = useState<number | null>(null);
  const [name, setName] = useState('');
  const [output, setOutput] = useState('1');
  const [extra, setExtra] = useState('');
  const [note, setNote] = useState('');
  const [active, setActive] = useState(true);
  const [lines, setLines] = useState<FormLine[]>(() => [{ key: ++seq, productId: null, qty: '1' }]);
  const [steps, setSteps] = useState<{ key: number; name: string; workCenterId: number | null; minutes: string }[]>([]);
  const centers = useGet<Center[]>('/production/centers').data ?? [];
  const send = useSend<Bom>('Reçete kaydedildi');
  useEffect(() => {
    const b = existing.data;
    if (!b) return;
    setProduct(b.productId); setName(b.name); setOutput(String(b.outputQty).replace('.', ',')); setExtra(b.extraCost ? String(b.extraCost).replace('.', ',') : ''); setNote(b.note ?? ''); setActive(b.active);
    setLines(b.lines.map((l) => ({ key: ++seq, productId: l.productId, qty: String(l.qty).replace('.', ',') })));
    setSteps(b.steps.map((x) => ({ key: ++seq, name: x.name, workCenterId: x.workCenterId, minutes: editNumber(x.minutes) })));
  }, [existing.data]);
  const patchStep = (key: number, p: Partial<(typeof steps)[number]>) => setSteps((x) => x.map((l) => (l.key === key ? { ...l, ...p } : l)));
  const patch = (key: number, p: Partial<FormLine>) => setLines((x) => x.map((l) => (l.key === key ? { ...l, ...p } : l)));
  const parsed = lines.map((l) => ({ productId: l.productId, qty: parseNumber(l.qty) }));
  const valid = !!productId && !!parseNumber(output) && parsed.every((l) => l.productId && l.qty) && steps.every((x) => x.name.trim());
  const label = (pid: number | null) => products.find((p) => p.id === pid);
  if (id && !existing.data) return <Page title="Reçete" back="/receteler"><Loaded q={existing}>{() => null}</Loaded></Page>;
  const b = existing.data;
  return (
    <Page title={b ? b.name : 'Yeni reçete'} sub={b ? `${b.orders} üretim yapıldı` : undefined} back="/receteler" narrow action={b && b.active ? <Link className="btn small primary" to={`/uretim/yeni?recete=${b.id}`}>Üretim emri aç</Link> : undefined}>
      <div className="card form">
        <div className="cell"><Picker label="Üretilen ürün" required options={products.filter((p) => p.tracked).map((p) => ({ id: p.id, label: p.label }))} value={productId} onChange={setProduct} hint="Stoğu tutulan bir ürün olmalı. Listede yoksa önce Stok'tan ürünü ekleyin." /></div>
        <div className="cell field"><label htmlFor="r-ad">Reçetenin adı</label><input id="r-ad" value={name} maxLength={160} placeholder="Boş bırakırsanız ürünün adı yazılır" onChange={(e) => setName(e.target.value)} /></div>
        <div className="cell half field"><label htmlFor="r-cikti">Bir üretimde kaç {label(productId)?.unit ?? 'adet'} çıkar? *</label><input id="r-cikti" inputMode="decimal" value={output} onChange={(e) => setOutput(e.target.value)} /><small>Aşağıdaki malzemeler bu kadar ürün içindir.</small></div>
        <div className="cell half field"><label htmlFor="r-ek">Birim başına ek maliyet (₺)</label><input id="r-ek" inputMode="decimal" value={extra} placeholder="0,00" onChange={(e) => setExtra(e.target.value)} /><small>İşçilik, enerji gibi; ürünün maliyetine eklenir.</small></div>
        <div className="cell field"><label htmlFor="r-not">Not</label><input id="r-not" value={note} maxLength={500} onChange={(e) => setNote(e.target.value)} /></div>
        {b && <div className="cell"><label className="check"><input type="checkbox" checked={active} onChange={(e) => setActive(e.target.checked)} /><span>Kullanımda<small>Kullanımdan kaldırılan reçeteyle yeni üretim emri açılmaz.</small></span></label></div>}
      </div>
      <Card title="Malzemeler" sub={[b?.unitCost != null ? `Bugünkü maliyetlerle birim maliyet ${money(b.unitCost)}` : null, b?.makeable != null ? `eldeki malzemeyle ${num(b.makeable)} ${b.unit} üretilebilir` : null].filter(Boolean).join(', ') || undefined}>
        {lines.map((l) => (
          <div className="buy-line" key={l.key}>
            {l.productId ? <button type="button" className="picked" onClick={() => patch(l.key, { productId: null })}><span>{label(l.productId)?.label ?? 'Malzeme'}</span><b>Değiştir</b></button>
              : <Picker label="Malzeme" options={products.filter((p) => p.id !== productId).map((p) => ({ id: p.id, label: p.label, hint: p.tracked ? `${num(p.stockQty)} ${p.unit}` : 'Hizmet' }))} value={null} onChange={(v) => patch(l.key, { productId: v })} />}
            <div className="buy-values">
              <div className="field"><label htmlFor={`rq${l.key}`}>Miktar{label(l.productId) ? ` (${label(l.productId)!.unit})` : ''}</label><input id={`rq${l.key}`} inputMode="decimal" value={l.qty} onChange={(e) => patch(l.key, { qty: e.target.value })} /></div>
              <button className="btn small quiet" disabled={lines.length === 1} onClick={() => setLines((x) => x.filter((y) => y.key !== l.key))}>Sil</button>
            </div>
          </div>
        ))}
        <div className="actions"><button className="btn" onClick={() => setLines((x) => [...x, { key: ++seq, productId: null, qty: '1' }])}>Malzeme ekle</button></div>
      </Card>
      <Card title="Adımlar" sub="İsteğe bağlı: kesim, montaj, boya gibi. Emir açılınca adımlar atölye ekranına düşer ve süresi tutulur." action={<Link className="btn small quiet" to="/uretim/istasyonlar">İş istasyonları</Link>}>
        {steps.map((x, i) => (
          <div className="buy-line" key={x.key}>
            <div className="field"><label htmlFor={`sa${x.key}`}>{i + 1}. adım</label><input id={`sa${x.key}`} value={x.name} maxLength={160} placeholder="Örn. Kesim" onChange={(e) => patchStep(x.key, { name: e.target.value })} /></div>
            <div className="buy-values">
              <div className="field"><label htmlFor={`sc${x.key}`}>İş istasyonu</label><Dropdown id={`sc${x.key}`} label="İş istasyonu" value={x.workCenterId ?? 0} onChange={(v) => patchStep(x.key, { workCenterId: Number(v) || null })}
                options={[{ id: 0, label: 'Belirtilmedi' }, ...centers.filter((c) => c.active || c.id === x.workCenterId).map((c) => ({ id: c.id, label: c.name }))]} /></div>
              <div className="field"><label htmlFor={`sm${x.key}`}>Süre (dakika)</label><input id={`sm${x.key}`} inputMode="decimal" value={x.minutes} placeholder="0" onChange={(e) => patchStep(x.key, { minutes: e.target.value })} /></div>
              <button className="btn small quiet" onClick={() => setSteps((y) => y.filter((z) => z.key !== x.key))}>Sil</button>
            </div>
          </div>))}
        {!steps.length && <p className="muted">Adım yazılmadı. Adımsız reçeteyle de üretim yapılır.</p>}
        <div className="actions"><button className="btn" onClick={() => setSteps((x) => [...x, { key: ++seq, name: '', workCenterId: null, minutes: '' }])}>Adım ekle</button></div>
      </Card>
      {b && b.orders === 0 && <div className="actions"><ConfirmButton className="btn danger" label="Reçeteyi sil" confirm="Sil" question={`"${b.name}" silinsin mi?`} onConfirm={() => send.mutate({ path: `/production/boms/${b.id}`, method: 'DELETE' }, { onSuccess: () => navigate('/receteler', { replace: true }) })} /></div>}
      <div className="dock"><button className="btn" onClick={() => navigate(-1)}>Vazgeç</button><button className="btn primary" disabled={!valid || send.isPending}
        onClick={() => send.mutate({ path: b ? `/production/boms/${b.id}` : '/production/boms', method: b ? 'PUT' : 'POST', body: { productId, name: name || null, outputQty: parseNumber(output), extraCost: parseNumber(extra) ?? 0, note: note || null, active, lines: parsed,
          steps: steps.map((x) => ({ name: x.name.trim(), workCenterId: x.workCenterId, minutes: parseNumber(x.minutes) ?? 0 })) } },
          { onSuccess: (r) => navigate(`/receteler/${r.id}`, { replace: true }) })}>{send.isPending ? 'Kaydediliyor…' : 'Kaydet'}</button></div>
    </Page>
  );
}

/**
 * Atölye ekranı: açık emirlerin bitmemiş adımları, iş istasyonuna göre. Tezgâhtaki tablet ya da telefon içindir: büyük düğmeler, az yazı.
 * "Başla" saati çalıştırır, "Duraklat" durdurur, "Bitir" adımı kapatır; ilk adım başlayınca emir de üretime girer. Yarım dakikada bir yenilenir.
 */
export function ShopFloor() {
  const q = useGet<Step[]>('/production/floor', true, 30_000);
  const [center, setCenter] = useState('');
  const send = useSend();
  const run = (s: Step, what: string) => send.mutate({ path: `/production/steps/${s.id}/${what}` });
  return (
    <Page title="Atölye" action={<Link data-view className="btn small" to="/uretim?g=pano">Pano</Link>}>
      <Loaded q={q}>{(rows) => {
        const names = [...new Set(rows.map((x) => x.workCenter ?? ''))].sort((a, b) => a.localeCompare(b, 'tr'));
        const shown = rows.filter((x) => !center || (x.workCenter ?? '') === (center === '-' ? '' : center));
        const running = rows.filter((x) => x.status === 'RUN').length;
        return <div className="stack">
          <div className="stats"><Stat label="Çalışan adım" value={num(running)} /><Stat label="Sıradaki" value={num(rows.filter((x) => x.status !== 'RUN' && x.ready).length)} hint="Önceki adımı bitmiş" /><Stat label="Bekleyen" value={num(rows.filter((x) => !x.ready).length)} hint="Önceki adım bitmedi" /></div>
          {names.length > 1 && <Chips value={center} onChange={setCenter} options={[['', 'Hepsi', rows.length], ...names.map((n): [string, string, number] => [n || '-', n || 'İstasyonsuz', rows.filter((x) => (x.workCenter ?? '') === n).length])]} />}
          <div className="floor">
            {shown.map((x) => (
              <section key={x.id} className={`floor-card ${x.status === 'RUN' ? 'run' : !x.ready ? 'wait' : ''}`}>
                <header><b>{x.name}</b><span className={`badge ${STEP[x.status][1]}`}>{!x.ready && x.status === 'WAIT' ? 'Sırası gelmedi' : STEP[x.status][0]}</span></header>
                <p className="floor-what">{num(x.qty)} {x.unit} {x.productName}</p>
                <p className="muted"><Link className="link-plain" to={`/uretim/${x.orderId}`}>{x.orderNo}</Link>{x.workCenter ? `, ${x.workCenter}` : ''}{x.plannedOn ? `, ${day(x.plannedOn)}` : ''}{x.plannedOn && x.plannedOn < today() ? ' (gecikti)' : ''}</p>
                <p className="floor-time">{mins(x.spentMin)}<small> / plan {mins(x.plannedMin)}</small>{x.worker && <small>, {x.worker}</small>}</p>
                <div className="floor-acts">
                  {x.status === 'RUN' ? <button className="btn" disabled={send.isPending} onClick={() => run(x, 'pause')}>Duraklat</button>
                    : <button className="btn primary" disabled={send.isPending} onClick={() => run(x, 'start')}>{x.status === 'PAUSE' ? 'Sürdür' : 'Başla'}</button>}
                  <button className={x.status === 'RUN' ? 'btn primary' : 'btn'} disabled={send.isPending} onClick={() => run(x, 'done')}>Bitir</button>
                </div>
              </section>))}
          </div>
          {!shown.length && <div className="card hint"><p>Bekleyen adım yok. Adımlar reçeteye yazılır; reçetesinde adım olan ürün için emir açılınca buraya düşer.</p></div>}
        </div>;
      }}</Loaded>
    </Page>
  );
}

/** Eksik malzeme: açık emirlerin toplam ihtiyacına stokta yetmeyenler. */
export function ProductionShortage({ me }: { me: Me }) {
  const q = useGet<Shortage[]>('/production/shortage');
  const buys = me.modules.includes('satinalma') && (me.access.satinalma === 'WRITE' || me.access.satinalma === 'FULL');
  return (
    <Page title="Eksik malzemeler" action={buys && <Link className="btn small primary" to="/siparisler/yeni">Sipariş ver</Link>} totals={[['Eksik malzeme', num(q.data?.length ?? 0), (q.data?.length ?? 0) > 0]]}>
      <Loaded q={q}>{(rows) => <Table rows={rows} rowKey={(r) => r.productId} to={(r) => `/stok/${r.productId}`} csv="eksik-malzemeler" empty="Açık üretim emirlerinin bütün malzemesi stokta var."
        columns={[{ head: 'Malzeme', cell: (r) => r.name, text: (r) => r.name, sort: (r) => r.name }, { head: 'Gereken', num: true, cell: (r) => `${num(r.need)} ${r.unit}`, text: (r) => r.need },
          { head: 'Stokta', num: true, cell: (r) => num(r.stock), text: (r) => r.stock }, { head: 'Yolda', num: true, cell: (r) => (r.coming ? num(r.coming) : ''), text: (r) => r.coming },
          { head: 'Eksik', num: true, cell: (r) => <b className="neg">{num(r.missing)}</b>, text: (r) => r.missing, sort: (r) => r.missing },
          { head: 'Yoldakiyle', num: true, cell: (r) => (r.missing - r.coming > 0 ? <span className="neg">{num(r.missing - r.coming)} eksik kalır</span> : 'Yetiyor'), text: (r) => Math.max(0, r.missing - r.coming) },
          { head: 'Emirler', cell: (r) => r.orders, text: (r) => r.orders }]}
        phone={(r) => ({ title: r.name, sub: `Gereken ${num(r.need)}, stokta ${num(r.stock)}${r.coming ? `, yolda ${num(r.coming)}` : ''}; ${r.orders}`, right: <b className="neg">{num(r.missing)} {r.unit}</b> })} />}</Loaded>
    </Page>
  );
}

/** İş istasyonları: adımın yapıldığı yer (tezgâh, makine, hat). Saat ücreti yalnızca bilgi olarak işçilik tutarını hesaplar. */
export function WorkCenters() {
  const q = useGet<Center[]>('/production/centers');
  const [sub, open] = useSub();
  const send = useSend('Kaydedildi');
  const cost = useMay('stok.maliyet');
  const fields: FieldSpec[] = [{ name: 'name', label: 'İstasyonun adı', required: true, hint: 'Örn. "Kesim tezgâhı", "Montaj hattı", "Boyahane"' },
    ...(cost ? [{ name: 'hourlyCost', label: 'Saat ücreti (₺)', type: 'number', hint: 'İsteğe bağlı. Emrin sayfasında işçilik tutarını bilgi olarak gösterir; stok maliyetine girmez.' } as FieldSpec] : []),
    { name: 'active', label: 'Kullanımda', type: 'check' }];
  const editing = sub?.startsWith('d-') ? q.data?.find((c) => c.id === Number(sub.slice(2))) : undefined;
  if (sub === 'yeni') return <FormPage title="Yeni iş istasyonu" fields={fields} initial={{ active: true }} busy={send.isPending} onClose={() => open(null)} onSubmit={(v) => send.mutate({ path: '/production/centers', body: v }, { onSuccess: () => open(null) })} />;
  if (editing) return <FormPage title="İş istasyonu" sub={editing.name} fields={fields} initial={editing} busy={send.isPending} onClose={() => open(null)}
    extra={<div className="actions"><ConfirmButton className="btn danger" label="İstasyonu sil" confirm="Sil" question={`"${editing.name}" silinecek. Reçetede ya da emirde kullanılmış istasyon silinmez; kullanımdan kaldırılır.`}
      onConfirm={() => send.mutate({ path: `/production/centers/${editing.id}`, method: 'DELETE' }, { onSuccess: () => open(null) })} /></div>}
    onSubmit={(v) => send.mutate({ path: `/production/centers/${editing.id}`, method: 'PUT', body: v }, { onSuccess: () => open(null) })} />;
  return (
    <Page title="İş istasyonları" action={<button className="btn primary small" onClick={() => open('yeni')}>Yeni istasyon</button>}>
      <Loaded q={q}>{(rows) => <Table rows={rows} rowKey={(c) => c.id} to={(c) => `?s=d-${c.id}`} faded={(c) => !c.active} empty="İş istasyonu yok. Reçetenin adımlarını istasyonlara bağlamak için ekleyin."
        columns={[{ head: 'İstasyon', cell: (c) => c.name, text: (c) => c.name, sort: (c) => c.name }, { head: 'Bekleyen adım', num: true, cell: (c) => c.waiting || '', text: (c) => c.waiting },
          ...(cost ? [{ head: 'Saat ücreti', num: true, cell: (c: Center) => (c.hourlyCost ? money(c.hourlyCost) : ''), text: (c: Center) => c.hourlyCost ?? 0 }] : [])]}
        phone={(c) => ({ title: c.name, sub: c.active ? `${c.waiting} bekleyen adım` : 'Kullanımda değil', right: c.hourlyCost ? money(c.hourlyCost) : undefined })} />}</Loaded>
    </Page>
  );
}
