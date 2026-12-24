import { Link, useNavigate, useParams, useSearchParams } from 'react-router-dom';
import { type Contract, type Customer, type Device, type FirmGroup, type Me, type TicketRow, useGet, usePage, useSend, useMay } from '../api';
import { day, money } from '../format';
import { Card, ConfirmButton, Facts, FormPage, Loaded, Page, Row, Stat, Table, Tabs, useSort, useSub } from '../ui';
import { RecordSide } from './Collab';
import { type StatementData, PrintButton } from '../doc';
import { StatementView, useStatementRange } from './Customers';
import { DeviceTable } from './Devices';
import { TicketTable } from './Tickets';

/**
 * Firma grubu: aynı sahibin ayrı vergi numaralı firmaları. Grup yalnızca bir addır; toplam bakiye gösterimdir,
 * fatura ve tahsilat her zaman tek firmaya yazılır.
 */
export function FirmGroupPage({ me }: { me: Me }) {
  const { id } = useParams();
  const navigate = useNavigate();
  const servis = me.modules.includes('servis');
  const groups = useGet<FirmGroup[]>('/customers/groups');
  const [params, setParams] = useSearchParams();
  const [sub, open] = useSub();
  const tab = params.get('t') ?? 'firma';
  // Grubun firmaları sunucuda süzülür; cihaz, servis ve sözleşme listeleri sekmesi açılınca istenir
  const firms = usePage<Customer>('/customers/page', { firm: id, f: 'hepsi' }, { size: 500 });
  const tickets = usePage<TicketRow, { presets: Record<string, number> }>('/tickets/page', { firmGroupId: id }, { size: 1, enabled: servis });
  const contracts = useGet<Contract[]>('/contracts', servis && me.modules.includes('satis') && tab === 'sozlesme');
  const send = useSend('Kaydedildi');
  const g = groups.data?.find((x) => String(x.id) === id);
  if (!g) return <Page title="Firma grubu" back="/musteriler"><Loaded q={groups}>{() => <p className="hint">Firma grubu bulunamadı.</p>}</Loaded></Page>;
  if (sub === 'ekstre') return <GroupStatementPage g={g} onClose={() => open(null)} />;
  if (sub === 'ad') return <FormPage title="Grubun adını değiştir" busy={send.isPending} onClose={() => open(null)} initial={g} fields={[{ name: 'name', label: 'Grup adı', required: true }]}
    onSubmit={(v) => send.mutate({ path: `/customers/groups/${g.id}`, method: 'PUT', body: v }, { onSuccess: () => open(null) })} />;
  const ids = new Set(firms.rows.map((c) => c.id));
  const total = firms.rows.reduce((s, c) => s + c.balance, 0);
  return (
    <Page title={g.name} sub="Firma grubu" back="/musteriler" action={<><button className="btn small" data-view onClick={() => open('ekstre')}>Grup ekstresi</button><button className="btn small" onClick={() => open('ad')}>Adını değiştir</button></>}>
      <div className="stats">
        <Stat label="Firma" value={firms.total} /><Stat label={total < 0 ? 'Grup alacaklı' : 'Toplam bakiye'} value={money(Math.abs(total))} hint="Firmaların bakiyeleri toplamı" />
        <Stat label="Vadesi geçen" value={money(firms.rows.reduce((s, c) => s + c.overdue, 0))} alert={firms.rows.some((c) => c.overdue > 0)} />
        {servis && <Stat label="Açık servis" value={tickets.facets?.presets.ACTIVE ?? 0} />}
      </div>
      <Tabs value={tab} onChange={(v) => setParams({ t: v }, { replace: true })} options={[['firma', 'Firmalar', firms.total], ...(servis ? [['cihaz', 'Cihazlar'], ['servis', 'Servis', tickets.total], ...(me.modules.includes('satis') ? [['sozlesme', 'Sözleşmeler']] : [])] as [string, string, number?][] : [])]} />
      {tab === 'firma' && <>
        <Table rows={firms.rows} rowKey={(c) => c.id} to={(c) => `/musteriler/${c.id}`} faded={(c) => !c.active} csv="firma-grubu" empty="Bu grupta firma yok. Müşteri kartını düzenleyip bu grubu seçin."
          columns={[{ head: 'Firma', cell: (c) => c.title, text: (c) => c.title, sort: (c) => c.title }, { head: 'Vergi no', cell: (c) => c.taxNo, text: (c) => c.taxNo ?? '' }, { head: 'Şehir', cell: (c) => c.city, text: (c) => c.city ?? '' },
            { head: 'Vadesi geçen', num: true, cell: (c) => (c.overdue > 0 ? <span className="neg">{money(c.overdue)}</span> : '–'), text: (c) => c.overdue, sort: (c) => c.overdue }, { head: 'Bakiye', num: true, cell: (c) => money(c.balance), text: (c) => c.balance, sort: (c) => c.balance }]}
          phone={(c) => ({ title: c.title, sub: [c.taxNo, c.city].filter(Boolean).join(', '), right: money(c.balance) })} />
        <div className="actions"><ConfirmButton className="btn danger" label="Grubu sil" confirm="Sil" question={`${g.name} grubu silinecek. Firmalar silinmez, yalnızca gruptan çıkar.`} onConfirm={() => send.mutate({ path: `/customers/groups/${g.id}`, method: 'DELETE' }, { onSuccess: () => navigate('/musteriler', { replace: true }) })} /></div>
      </>}
      {tab === 'cihaz' && <GroupDevices firmGroupId={g.id} />}
      {tab === 'servis' && <GroupTickets firmGroupId={g.id} />}
      {tab === 'sozlesme' && <Loaded q={contracts}>{(list) => <Table rows={list.filter((x) => ids.has(x.customerId))} rowKey={(x) => x.id} to={(x) => `/sozlesmeler/${x.id}`} faded={(x) => !x.active} empty="Sözleşme yok."
        columns={[{ head: 'Cihaz', cell: (x) => x.deviceLabel, sort: (x) => x.deviceLabel }, { head: 'Firma', cell: (x) => x.customerTitle, sort: (x) => x.customerTitle }, { head: 'Bitiş', cell: (x) => day(x.endOn), sort: (x) => x.endOn }, { head: 'Aylık ücret', num: true, cell: (x) => money(x.monthlyFee), sort: (x) => x.monthlyFee }]}
        phone={(x) => ({ title: x.deviceLabel, sub: `${x.customerTitle}, bitiş ${day(x.endOn)}`, right: money(x.monthlyFee) })} />}</Loaded>}
    </Page>
  );
}

function GroupDevices({ firmGroupId }: { firmGroupId: number }) {
  const sorting = useSort();
  const page = usePage<Device>('/devices/page', { firmGroupId, ...sorting.params });
  return <Loaded q={page.q}>{() => <DeviceTable rows={page.rows} paged={{ ...page, sort: sorting.sort, onSort: sorting.setSort }} />}</Loaded>;
}
function GroupTickets({ firmGroupId }: { firmGroupId: number }) {
  const sorting = useSort();
  const page = usePage<TicketRow>('/tickets/page', { firmGroupId, ...sorting.params });
  return <Loaded q={page.q}>{() => <TicketTable rows={page.rows} paged={{ ...page, sort: sorting.sort, onSort: sorting.setSort }} />}</Loaded>;
}

/** Firma grubunun ekstresi: her firmanın hareketleri ayrı bölümde, sonda grup toplamı. Cariler ayrı kalır; toplam yalnızca gösterimdir. */
function GroupStatementPage({ g, onClose }: { g: FirmGroup; onClose: () => void }) {
  const r = useStatementRange();
  const q = useGet<{ customerId: number; title: string; statement: StatementData }[]>(`/customers/groups/${g.id}/statement${r.query ? `?${r.query}` : ''}`);
  const parts = q.data ?? [];
  const total = parts.reduce((s, p) => s + p.statement.closing, 0);
  return (
    <Page title="Grup ekstresi" sub={g.name} onBack={onClose} action={parts.length > 0 && <PrintButton className="btn small primary" label="Yazdır / PDF / E-posta" doc={{ kind: 'Hesap ekstresi', no: r.range, date: r.now, lines: [], net: 0, vat: 0, total,
      customer: { title: g.name, address: `Firma grubu, ${parts.length} firma` }, statements: parts, ref: { kind: 'GROUP', id: g.id, query: r.query, body: r.body } }} />}>
      <div className="card pad stack">{r.controls}</div>
      <Loaded q={q}>{(list) => <>
        <div className="stats"><Stat label="Firma" value={list.length} /><Stat label={total < 0 ? 'Grup alacaklı' : 'Grup toplamı'} value={money(Math.abs(total))} hint="Firmaların dönem sonu bakiyeleri" /></div>
        {list.map((p) => <section key={p.customerId} className="stack"><h2 className="form-section"><Link className="link-plain" to={`/musteriler/${p.customerId}`}>{p.title}</Link></h2><StatementView s={p.statement} opening={!!r.a} open={r.open} now={r.now} /></section>)}
        {!list.length && <p className="hint">Bu grupta firma yok.</p>}
      </>}</Loaded>
    </Page>
  );
}

interface Payment { id: number; customerId: number; customerTitle: string; date: string; amount: number; method: string | null; reference: string | null; linkKind: 'INVOICE' | 'SALE' | 'TICKET' | null; linkId: number | null; note: string | null; senderAccount: string | null; cancelled: boolean; createdBy: string }
const DOC = { INVOICE: ['Fatura', '/faturalar/'], SALE: ['Satış', '/satislar/'], TICKET: ['Servis kaydı', '/servis/'] } as const;

/** Tahsilatın kendi sayfası: açıklama ve gönderen hesap düzeltilir, dekont eklenir, not düşülür. Tutar ve tarih değişmez; yanlış tahsilat iptal edilir. */
export function PaymentPage() {
  const { id } = useParams();
  const edits = useMay('musteri.tahsilat');
  const q = useGet<Payment>(`/customers/payments/${id}`);
  const [sub, open] = useSub();
  const send = useSend('Kaydedildi');
  const p = q.data;
  if (!p) return <Page title="Tahsilat" back="/musteriler"><Loaded q={q}>{() => null}</Loaded></Page>;
  if (sub === 'duzenle') return <FormPage title="Tahsilat bilgileri" sub={`${p.customerTitle}, ${money(p.amount)}`} busy={send.isPending} onClose={() => open(null)} initial={p}
    fields={[{ name: 'note', label: 'Açıklama', type: 'area' }, { name: 'senderAccount', label: 'Gönderen hesap / IBAN' }]}
    extra={<p className="muted">Tutar ve tarih sonradan değiştirilemez. Yanlış girildiyse tahsilatı iptal edip yeniden girin.</p>}
    onSubmit={(v) => send.mutate({ path: `/customers/payments/${p.id}`, method: 'PUT', body: v }, { onSuccess: () => open(null) })} />;
  return (
    <Page title={`Tahsilat, ${money(p.amount)}`} sub={p.customerTitle} back={`/musteriler/${p.customerId}?t=hareket`} action={<>{p.cancelled && <span className="badge gray">İptal edildi</span>}{edits && !p.cancelled && <button className="btn small" onClick={() => open('duzenle')}>Düzenle</button>}</>}>
      <div className="grid main">
        <div className="stack">
          <Card title="Bilgiler"><Row to={`/musteriler/${p.customerId}`} title={p.customerTitle} sub="Müşteri kartını aç" />
            <Facts items={[['Tutar', money(p.amount)], ['Tarih', day(p.date)], ['Ödeme yöntemi', p.method], ['Hangi belge için', p.linkKind && p.linkId ? <Link className="link-plain" to={DOC[p.linkKind][1] + p.linkId}>{DOC[p.linkKind][0]} {p.reference}</Link> : 'Belgeye bağlanmadı, en eski borçtan düşülür'],
              ['Gönderen hesap', p.senderAccount ?? '–'], ['Açıklama', p.note ?? '–'], ['Kaydeden', p.createdBy]]} /></Card>
          {edits && !p.cancelled && <div className="actions"><ConfirmButton className="btn danger" label="Tahsilatı iptal et" confirm="İptal et" disabled={send.isPending}
            question={`${money(p.amount)} tahsilat iptal edilecek: müşterinin borcu ve bağlı belge yeniden açılır, para kasadan ya da bankadan geri çıkar. Kayıt silinmez, iptal edildi olarak kalır.`} onConfirm={() => send.mutate({ path: `/customers/payments/${p.id}/cancel` })} /></div>}
        </div>
        <RecordSide entity="PAYMENT" id={p.id} />
      </div>
    </Page>
  );
}
