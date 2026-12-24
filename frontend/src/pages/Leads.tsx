import { useState } from 'react';
import { Link, useNavigate, useParams, useSearchParams } from 'react-router-dom';
import { type Me, type Option, useDebounced, useGet, usePage, useSend } from '../api';
import { FilterBox } from '../filter';
import { day, moment, money, num } from '../format';
import { Dropdown, PickButton } from '../select';
import { Card, ConfirmButton, Facts, type FieldSpec, FormPage, Loaded, Page, Row, Table, useSort, useSub } from '../ui';
import { RecordSide } from './Collab';

interface Lead { id: number; no: string; title: string; customerId: number | null; who: string | null; contactName: string | null; phone: string | null; email: string | null; stageId: number; stage: string;
  status: 'OPEN' | 'WON' | 'LOST'; expectedAmount: number | null; probability: number; expectedClose: string | null; ownerUserId: number | null; owner: string | null; createdAt: string }
interface Detail { lead: Lead; companyName: string | null; sourceId: number | null; sourceName: string | null; lostReasonId: number | null; lostReason: string | null; note: string | null;
  saleId: number | null; saleNo: string | null; saleStatus: string | null; closedAt: string | null }
interface Named { id: number; name: string }
interface Options { stages: Named[]; reasons: Named[]; sources: Named[]; users: Named[]; sales: boolean }
interface Facets { stages: { id: number; name: string; count: number; amount: number }[]; counts: Record<string, number>; sums: { expected: number; weighted: number } }

const STATUS: Record<string, [string, string]> = { OPEN: ['Açık', 'blue'], WON: ['Kazanıldı', 'green'], LOST: ['Kaybedildi', 'gray'] };
const Badge = ({ l }: { l: Lead }) => <span className={`badge ${l.status === 'OPEN' ? 'blue' : STATUS[l.status][1]}`}>{l.status === 'OPEN' ? l.stage : STATUS[l.status][0]}</span>;

/** Fırsatlar: liste ya da aşamalara göre pano. Süzgeç, arama, sıralama ve toplamlar sunucuda hesaplanır. */
export function Leads() {
  const [params, setParams] = useSearchParams();
  const board = params.get('g') === 'pano';
  const [q, setQ] = useState('');
  const [f, setF] = useState('acik');
  const [stage, setStage] = useState('');
  const [who, setWho] = useState('');
  const sorting = useSort();
  const options = useGet<Options>('/leads/options').data;
  const page = usePage<Lead, Facets>('/leads/page', { q: useDebounced(q), f, stage, kim: who, ...sorting.params }, { enabled: !board });
  const cards = useGet<Lead[]>(`/leads/board${who ? '?kim=ben' : ''}`, board);
  const c = page.facets?.counts;
  return (
    <Page title="Fırsatlar" views={{ value: board ? 'pano' : 'liste', onChange: (v: string) => setParams(v === 'pano' ? { g: 'pano' } : {}, { replace: true }), options: [['liste', 'Liste'], ['pano', 'Pano']] }}
      action={<Link className="btn primary small" to="/firsatlar/yeni">Yeni fırsat</Link>}
      totals={board ? undefined : [['Fırsat', num(page.total)], ['Beklenen', money(page.facets?.sums.expected ?? 0)], ['Olasılıkla', money(page.facets?.sums.weighted ?? 0)]]}>
      {!board && <FilterBox q={q} onQ={setQ} placeholder="Fırsat, firma, kişi ya da telefon ara" groups={[
        { label: 'Durum', value: f, onChange: setF, options: [['acik', 'Açık', c?.acik], ['kazanilan', 'Kazanılan', c?.kazanilan], ['kaybedilen', 'Kaybedilen', c?.kaybedilen], ['hepsi', 'Tümü']] },
        { label: 'Aşama', value: stage, onChange: setStage, options: [['', 'Bütün aşamalar'], ...(options?.stages ?? []).map((s): [string, string, number?] => [String(s.id), s.name, page.facets?.stages.find((x) => x.id === s.id)?.count])] },
        { label: 'Sorumlu', value: who, onChange: setWho, options: [['', 'Herkes'], ['ben', 'Benim fırsatlarım']] }]} />}
      {board && <FilterBox q="" onQ={() => undefined} placeholder="Panoda açık fırsatlar görünür" groups={[{ label: 'Sorumlu', value: who, onChange: setWho, options: [['', 'Herkes'], ['ben', 'Benim fırsatlarım']] }]} />}
      {!board && <Loaded q={page.q}>{() => <Table rows={page.rows} rowKey={(l) => l.id} to={(l) => `/firsatlar/${l.id}`} csv="firsatlar" empty="Bu seçimle fırsat yok." faded={(l) => l.status === 'LOST'} paged={{ ...page, sort: sorting.sort, onSort: sorting.setSort }}
        columns={[{ head: 'No', cell: (l) => l.no, text: (l) => l.no, sortKey: 'no' }, { head: 'Fırsat', cell: (l) => l.title, text: (l) => l.title, sortKey: 'title' }, { head: 'Kim', cell: (l) => l.who ?? '', text: (l) => l.who ?? '', sortKey: 'who' },
          { head: 'Aşama', cell: (l) => <Badge l={l} />, text: (l) => (l.status === 'OPEN' ? l.stage : STATUS[l.status][0]), sortKey: 'stage' },
          { head: 'Beklenen', num: true, cell: (l) => (l.expectedAmount != null ? money(l.expectedAmount) : ''), text: (l) => l.expectedAmount ?? '', sortKey: 'amount' }, { head: 'Olasılık', num: true, cell: (l) => `%${l.probability}`, text: (l) => l.probability },
          { head: 'Tahmini kapanış', cell: (l) => (l.expectedClose ? day(l.expectedClose) : ''), text: (l) => l.expectedClose ?? '', sortKey: 'close' }, { head: 'Sorumlu', cell: (l) => l.owner ?? '', text: (l) => l.owner ?? '', sortKey: 'owner' }]}
        phone={(l) => ({ title: l.title, sub: [l.who, l.no].filter(Boolean).join(', '), right: <>{l.expectedAmount != null && money(l.expectedAmount)}<Badge l={l} /></> })} />}</Loaded>}
      {board && <Loaded q={cards}>{(rows) => (
        <div className="board" style={{ gridTemplateColumns: `repeat(${Math.max(1, options?.stages.length ?? 1)}, minmax(240px, 1fr))` }}>
          {(options?.stages ?? []).map((s) => {
            const items = rows.filter((l) => l.stageId === s.id);
            return (
              <section key={s.id} className="lane blue">
                <h2>{s.name}<span>{items.length}</span></h2>
                {items.length > 0 && <small className="muted" style={{ padding: '0 6px' }}>{money(items.reduce((n, l) => n + (l.expectedAmount ?? 0), 0))}</small>}
                {items.slice(0, 60).map((l) => (
                  <Link key={l.id} to={`/firsatlar/${l.id}`} className="ticket">
                    <b>{l.title}</b><span className="clamp">{l.who}</span>
                    <span className="ticket-foot"><small>{l.expectedAmount != null ? money(l.expectedAmount) : l.no}{l.expectedClose ? `, ${day(l.expectedClose)}` : ''}</small><small>{l.owner}</small></span>
                  </Link>))}
                {!items.length && <p className="lane-empty">Fırsat yok</p>}
              </section>
            );
          })}
        </div>)}</Loaded>}
    </Page>
  );
}

const fieldsOf = (o: Options, customers: Option[]): FieldSpec[] => [
  { name: 'title', label: 'Fırsat', required: true, hint: 'Ne satılabilir? Örn. "20 yazıcılık kiralama", "Yıllık bakım anlaşması"' },
  { name: 'customerId', label: 'Müşteri', type: 'pick', pick: customers.map((c) => ({ id: c.id, label: c.label })), hint: 'Kartı olan müşteriyse seçin; değilse aşağıya firma ve kişiyi yazın.' },
  { name: 'companyName', label: 'Firma', half: true, show: (v) => !v.customerId }, { name: 'contactName', label: 'Görüşülen kişi', half: true },
  { name: 'phone', label: 'Telefon', type: 'tel', half: true }, { name: 'email', label: 'E-posta', type: 'email', half: true },
  { name: 'expectedAmount', label: 'Beklenen tutar (₺)', type: 'number', half: true, hint: 'KDV hariç' }, { name: 'probability', label: 'Olasılık (%)', type: 'int', half: true },
  { name: 'expectedClose', label: 'Tahmini kapanış', type: 'date', half: true }, { name: 'stageId', label: 'Aşama', type: 'select', half: true, options: o.stages.map((s) => ({ value: String(s.id), label: s.name })) },
  { name: 'sourceId', label: 'Nereden geldi?', type: 'select', half: true, options: [{ value: '', label: 'Belirtilmedi' }, ...o.sources.map((s) => ({ value: String(s.id), label: s.name }))] },
  { name: 'ownerUserId', label: 'Sorumlu', type: 'select', half: true, options: o.users.map((u) => ({ value: String(u.id), label: u.name })) },
  { name: 'note', label: 'Not', type: 'area' },
];
const bodyOf = (v: Record<string, any>) => ({ ...v, customerId: v.customerId ?? null, companyName: v.customerId ? null : v.companyName, stageId: Number(v.stageId) || null, sourceId: Number(v.sourceId) || null,
  ownerUserId: Number(v.ownerUserId) || null, probability: v.probability ?? 50, expectedClose: v.expectedClose || null });

export function NewLead() {
  const navigate = useNavigate();
  const [params] = useSearchParams();
  const o = useGet<Options>('/leads/options');
  const customers = useGet<Option[]>('/lookup/customers').data ?? [];
  const send = useSend<Detail>('Fırsat açıldı');
  const me = useGet<Me>('/auth/me').data;
  if (!o.data) return <Page title="Yeni fırsat" back="/firsatlar"><Loaded q={o}>{() => null}</Loaded></Page>;
  return <FormPage title="Yeni fırsat" fields={fieldsOf(o.data, customers)} busy={send.isPending} onClose={() => navigate(-1)}
    initial={{ customerId: Number(params.get('musteri')) || null, stageId: String(o.data.stages[0]?.id ?? ''), probability: 50, sourceId: '', ownerUserId: String(me?.id ?? '') }}
    onSubmit={(v) => send.mutate({ path: '/leads', body: bodyOf(v) }, { onSuccess: (d) => navigate(`/firsatlar/${d.lead.id}`, { replace: true }) })} />;
}

export function LeadPage() {
  const { id } = useParams();
  const navigate = useNavigate();
  const q = useGet<Detail>(`/leads/${id}`);
  const o = useGet<Options>('/leads/options').data;
  const [sub, open] = useSub();
  const customers = useGet<Option[]>('/lookup/customers', sub === 'duzenle').data ?? [];
  const d = q.data;
  // Teklif bağlamak için müşterinin satışları; yalnızca Satış uygulaması açıkken ve müşteri kartı varken istenir
  const sales = useGet<{ id: number; no: string; status: string; net: number }[]>(`/sales?customerId=${d?.lead.customerId}`, !!o?.sales && !!d?.lead.customerId && !d.saleId).data ?? [];
  const send = useSend('Kaydedildi');
  if (!d || !o) return <Page title="Fırsat" back="/firsatlar"><Loaded q={q}>{() => null}</Loaded></Page>;
  const l = d.lead;
  const close = { onSuccess: () => open(null) };
  const run = (path: string, method = 'POST', body: unknown = {}) => send.mutate({ path: `/leads/${l.id}${path}`, method, body });
  if (sub === 'duzenle') return <FormPage title="Fırsatı düzenle" sub={l.no} fields={fieldsOf(o, customers)} busy={send.isPending} onClose={() => open(null)}
    initial={{ ...l, companyName: d.companyName, sourceId: String(d.sourceId ?? ''), stageId: String(l.stageId), ownerUserId: String(l.ownerUserId ?? ''), note: d.note }}
    onSubmit={(v) => send.mutate({ path: `/leads/${l.id}`, method: 'PUT', body: bodyOf(v) }, close)} />;
  if (sub === 'kayip') return <FormPage title="Fırsat kaybedildi" sub={`${l.no} ${l.title}`} submit="Kaybedildi olarak kapat" busy={send.isPending} onClose={() => open(null)}
    fields={[{ name: 'reasonId', label: 'Neden kaybedildi?', type: 'select', required: true, options: o.reasons.map((r) => ({ value: String(r.id), label: r.name })) }, { name: 'note', label: 'Açıklama', type: 'area' }]}
    onSubmit={(v) => send.mutate({ path: `/leads/${l.id}/lost`, body: { reasonId: Number(v.reasonId), note: v.note } }, close)} />;
  const isOpen = l.status === 'OPEN';
  return (
    <Page title={l.title} sub={[l.no, l.who].filter(Boolean).join(', ')} back="/firsatlar" action={<>
      {isOpen ? <PickButton title="Aşama" className="btn small status blue" disabled={send.isPending} value={[l.stageId]} options={o.stages.map((s) => ({ id: s.id, label: s.name }))} onPick={(v) => run('/stage', 'PUT', { stageId: v })}>
        {l.stage}<svg viewBox="0 0 20 20" width="16" height="16" aria-hidden="true"><path d="M5 7.5l5 5 5-5" fill="none" stroke="currentColor" strokeWidth="1.8" strokeLinecap="round" strokeLinejoin="round" /></svg></PickButton>
        : <span className={`badge ${STATUS[l.status][1]}`}>{STATUS[l.status][0]}</span>}
      {isOpen && <button className="btn small" disabled={send.isPending} onClick={() => open('kayip')}>Kaybedildi</button>}
      {isOpen && <button className="btn small primary" disabled={send.isPending} onClick={() => run('/won')}>Kazanıldı</button>}
      {!isOpen && <button className="btn small" disabled={send.isPending} onClick={() => run('/reopen')}>Yeniden aç</button>}</>}>
      <div className="grid main">
        <div className="stack">
          <Card title="Bilgiler" action={<button className="btn small" onClick={() => open('duzenle')}>Düzenle</button>}>
            <Facts items={[['Müşteri', l.customerId ? <Link className="link-plain" to={`/musteriler/${l.customerId}`}>{l.who}</Link> : d.companyName], ['Görüşülen kişi', l.contactName],
              ['Telefon', l.phone && <a className="link-plain" href={`tel:${l.phone}`}>{l.phone}</a>], ['E-posta', l.email], ['Beklenen tutar', l.expectedAmount != null && money(l.expectedAmount)], ['Olasılık', `%${l.probability}`],
              ['Olasılıkla', l.expectedAmount != null && isOpen && money(Math.round(l.expectedAmount * l.probability) / 100)], ['Tahmini kapanış', l.expectedClose && day(l.expectedClose)], ['Nereden geldi', d.sourceName], ['Sorumlu', l.owner],
              ['Açıldı', moment(l.createdAt)], ['Kapandı', d.closedAt && moment(d.closedAt)], ['Kaybetme nedeni', d.lostReason], ['Not', d.note && <span className="pre">{d.note}</span>]]} />
            {!l.customerId && <div className="actions"><ConfirmButton className="btn" label="Müşteriye çevir" confirm="Müşteri kartı aç" disabled={send.isPending}
              question={`${d.companyName ?? l.contactName} için müşteri kartı açılacak; telefon ve e-posta karta taşınır. Teklif yazabilmek için müşteri kartı gerekir.`} onConfirm={() => run('/customer')} /></div>}
          </Card>
          {o.sales && <Card title="Teklif" sub="Teklif Satış uygulamasında yazılır ve bu fırsata bağlanır; tutarı beklenen tutar olur">
            {d.saleId ? <Row to={`/satislar/${d.saleId}`} title={d.saleNo} sub={d.saleStatus === 'QUOTE' ? 'Teklif, onay bekliyor' : d.saleStatus === 'CANCELLED' ? 'İptal edildi' : 'Satışa döndü'}
              right={<button className="btn small quiet" onClick={(e) => { e.preventDefault(); run('/sale', 'PUT', { saleId: null }); }}>Bağı kaldır</button>} />
              : !l.customerId ? <p className="muted">Teklif yazmak için önce fırsatı müşteriye çevirin.</p> : <>
                {sales.length > 0 && <div className="field pad"><label htmlFor="teklif-bag">Yazılmış teklifi bağla</label><Dropdown id="teklif-bag" label="Teklif ya da satış" value={null} onChange={(v) => run('/sale', 'PUT', { saleId: v })}
                  options={sales.filter((s) => s.status !== 'CANCELLED').map((s) => ({ id: s.id, label: `${s.no}, ${money(s.net)}` }))} /></div>}
                <div className="actions"><Link className="btn" to={`/satislar/teklif?musteri=${l.customerId}`}>Yeni teklif yaz</Link></div>
                <p className="muted">Teklifi kaydettikten sonra buraya dönüp listeden bağlayın.</p></>}
            {d.saleId && d.saleStatus !== 'QUOTE' && d.saleStatus !== 'CANCELLED' && isOpen && <p className="muted">Teklif satışa dönmüş. Fırsatı "Kazanıldı" olarak kapatabilirsiniz.</p>}
          </Card>}
          <div className="actions"><ConfirmButton className="btn danger" label="Fırsatı sil" confirm="Sil" disabled={send.isPending} question={`${l.no} silinecek. Yanlış açılan kayıt içindir; gerçekleşmeyen fırsatı silmek yerine "Kaybedildi" ile kapatın.`}
            onConfirm={() => send.mutate({ path: `/leads/${l.id}`, method: 'DELETE' }, { onSuccess: () => navigate('/firsatlar', { replace: true }) })} /></div>
        </div>
        <RecordSide entity="LEAD" id={l.id} />
      </div>
    </Page>
  );
}
