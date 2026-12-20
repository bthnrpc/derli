import { useState } from 'react';
import { FilterBox, groupBy } from '../filter';
import { Link, useNavigate, useParams, useSearchParams } from 'react-router-dom';
import { type Device, type Me, type Option, type ProductOption, type Reading, type SiteOption, type TicketRow, useDebounced, useGet, usePage, useSend } from '../api';
import { Chart, seriesColor } from '../charts';
import { day, num, today } from '../format';
import { Card, ConfirmButton, Facts, type FieldSpec, FormPage, Loaded, Page, type Paged, Row, Stat, Table, useSort, useSub } from '../ui';
import { ExtraCard, useExtraFields } from './Extra';
import { TicketTable } from './Tickets';
import { RecordSide } from './Collab';

const warranty = (d: Device) => !!d.warrantyUntil && d.warrantyUntil >= today();

/**
 * Cihazın nereden olduğu, tek soruda: bizden satın alındı, bizden kiralandı (cihaz bizim), başka yerden alınmış.
 * Seçenekler sabittir; stok ve kiralama kuralları buna bağlıdır.
 */
export const WHERE: [string, string][] = [['SOLD', 'Bizden satın aldı'], ['RENTED', 'Bizden kiraladı'], ['OTHER', 'Başka yerden almış'], ['', 'Belirtilmemiş'], ['RETURNED', 'Kiradan döndü']];
export const whereOf = (d: Device) => (d.ownership === 'CUSTOMER' ? d.origin ?? '' : d.ownership);
export const whereName = (d: Device) => WHERE.find(([k]) => k === whereOf(d))![1];

/** Müşteri cihazları: arama, süzgeç, sıralama ve gruplama sunucuda yapılır, kayıtlar sayfa sayfa gelir. */
export function Devices() {
  const [q, setQ] = useState('');
  const [f, setF] = useState('');
  const [where, setWhere] = useState('all');
  const [by, setBy] = useState('');
  const extra = useExtraFields('DEVICE');
  const sorting = useSort();
  // "Belirtilmemiş" seçeneğinin değeri boş olduğu için sunucuya NONE olarak gider
  const page = usePage<Device, { groups?: Record<string, number> }>('/devices/page', { q: useDebounced(q), f, where: where === 'all' ? '' : where || 'NONE', group: by, ...sorting.params, ...extra.params });
  const groupOf = (d: Device) => ({ nereden: whereName(d), musteri: d.customerTitle, marka: d.brand, satici: d.boughtFrom ?? (whereOf(d) === 'OTHER' ? 'Satıcı yazılmamış' : 'Başka yerden alınmamış') })[by] ?? extra.groupOf(by, d.id, page.extras) ?? '';
  const raw = (d: Device) => extra.rawOf(by, d.id, page.extras) ?? ({ nereden: whereOf(d), musteri: String(d.customerId), marka: d.brand, satici: d.boughtFrom ?? '' })[by] ?? '';
  return (
    <Page title="Müşteri cihazları" action={<Link className="btn primary small" to="/cihazlar/yeni">Yeni müşteri cihazı</Link>}>
      <FilterBox q={q} onQ={setQ} placeholder="Seri no, model, müşteri ara" groups={[{ label: 'Durum', value: f, onChange: setF, options: [['', 'Tüm cihazlar'], ['garanti', 'Garantisi sürenler'], ['bakim', 'Bakımı gelenler'], ['pasif', 'Pasif']] },
        { label: 'Nereden', value: where, onChange: setWhere, options: [['all', 'Hepsi'], ...WHERE.filter(([k]) => k !== 'RETURNED')] }, ...extra.groups,
        groupBy(by, setBy, [['nereden', 'Nereden olduğuna göre'], ['musteri', 'Müşteriye göre'], ['marka', 'Markaya göre'], ['satici', 'Alındığı yere göre'], ...extra.groupOptions])]} />
      <Loaded q={page.q}>{() => <DeviceTable rows={page.rows} csv="musteri-cihazlari" group={by ? groupOf : undefined} more={extra.columns(page.extras)}
        paged={{ ...page, sort: sorting.sort, onSort: sorting.setSort, groupCount: by ? (d) => page.facets?.groups?.[raw(d)] : undefined }} />}</Loaded>
    </Page>
  );
}

export const DeviceTable = ({ rows, hideCustomer, csv, group, more = [], paged }: { rows: Device[]; hideCustomer?: boolean; csv?: string; group?: (d: Device) => string; paged?: Paged<Device>;
  more?: { head: string; cell: (r: { id: number }) => string; text: (r: { id: number }) => string }[] }) => (
  <Table rows={rows} rowKey={(d) => d.id} to={(d) => `/cihazlar/${d.id}`} faded={(d) => !d.active} csv={csv} group={group} paged={paged} empty="Cihaz yok."
    columns={[
      { head: 'Cihaz', cell: (d) => `${d.brand} ${d.model}`, text: (d) => `${d.brand} ${d.model}`, sort: (d) => `${d.brand} ${d.model}`, sortKey: 'device' }, { head: 'Seri no', cell: (d) => d.serialNo, text: (d) => d.serialNo, sort: (d) => d.serialNo, sortKey: 'serial' },
      ...(hideCustomer ? [] : [{ head: 'Müşteri', cell: (d: Device) => d.customerTitle, text: (d: Device) => d.customerTitle, sort: (d: Device) => d.customerTitle, sortKey: 'customer' }]),
      ...(rows.some((d) => d.siteName) ? [{ head: 'Müşteri şubesi', cell: (d: Device) => d.siteName, text: (d: Device) => d.siteName ?? '', sort: (d: Device) => d.siteName ?? '', sortKey: 'site' }] : []),
      { head: 'Nereden', cell: (d) => (d.ownership === 'RENTED' ? <span className="badge blue">Bizden kiraladı</span> : whereOf(d) === '' ? <span className="muted">Belirtilmemiş</span> : `${whereName(d)}${d.boughtFrom ? `, ${d.boughtFrom}` : ''}`), text: whereName, sort: whereName, sortKey: 'where' },
      ...more,
      { head: 'Yeri', cell: (d) => d.location, text: (d) => d.location ?? '' }, { head: 'Sonraki bakım', cell: (d) => (d.nextMaintenanceOn ? <span className={d.nextMaintenanceOn <= today() ? 'neg' : ''}>{day(d.nextMaintenanceOn)}</span> : '–'), text: (d) => d.nextMaintenanceOn ?? '', sort: (d) => d.nextMaintenanceOn ?? '9', sortKey: 'maintenance' },
      { head: 'Garanti', cell: (d) => (warranty(d) ? <span className="badge green">{day(d.warrantyUntil)}</span> : '–'), text: (d) => d.warrantyUntil ?? '', sort: (d) => d.warrantyUntil ?? '', sortKey: 'warranty' },
    ]}
    phone={(d) => ({ title: `${d.brand} ${d.model}`, sub: [!hideCustomer && d.customerTitle, d.siteName, d.serialNo, d.location].filter(Boolean).join(', '), right: d.ownership === 'RENTED' ? <span className="badge blue">Kirada</span> : warranty(d) && <span className="badge green">Garantili</span> })} />
);

export function NewDevice() {
  const [params] = useSearchParams();
  const navigate = useNavigate();
  // Satıştan gelindiyse ürün adı marka ve model olarak hazır gelir
  const name = (params.get('urun') ?? '').trim();
  // Satıştan gelindiyse cihaz "bizden satın aldı" olarak ve o satışa bağlı açılır
  const saleId = Number(params.get('satis')) || undefined;
  return <DeviceForm customerId={Number(params.get('musteri')) || undefined} prefill={{ ...(name ? { brand: name.split(' ')[0], model: name.split(' ').slice(1).join(' ') } : {}), ...(saleId ? { where: 'SOLD', saleId } : {}) }} onClose={() => navigate(-1)} onSaved={(d) => navigate(params.get('sonra') === 'sozlesme' ? `/sozlesmeler/yeni?cihaz=${d.id}` : `/cihazlar/${d.id}`, { replace: true })} />;
}

function DeviceForm({ device, customerId, prefill, onClose, onSaved }: { device?: Device; customerId?: number; prefill?: { brand?: string; model?: string; where?: string; saleId?: number }; onClose: () => void; onSaved: (d: Device) => void }) {
  const customers = useGet<Option[]>('/lookup/customers');
  const sites = useGet<SiteOption[]>('/lookup/customer-sites');
  const sellers = useGet<string[]>('/devices/bought-from');
  const send = useSend<Device>('Cihaz kaydedildi');
  const me = useGet<Me>('/auth/me').data;
  // Stok modülü açıksa stoktaki bir ürün kiraya verilebilir: stoktan düşer, cihaz "bizden kiraladı" olur
  const stok = !!me?.modules.includes('stok') && !device;
  const satis = !!me?.modules.includes('satis');
  const products = useGet<ProductOption[]>('/lookup/products', stok);
  const sales = useGet<{ id: number; no: string; customerId: number; orderDate: string }[]>('/sales/options', satis);
  if (!sites.data || !sellers.data) return null;
  // Stoktan kiraya verilmiş ya da kiradan dönmüş cihazın nereden olduğu değişmez; stok hareketi ona bağlıdır
  const fixed = !!device?.productId || device?.ownership === 'RETURNED';
  const fields: FieldSpec[] = [
    { name: 'customerId', label: 'Müşteri', type: 'pick', required: true, pick: customers.data ?? [], section: 'Cihaz' },
    { name: 'siteId', label: 'Müşterinin şubesi', type: 'pick', pick: (v) => sites.data!.filter((x) => x.customerId === v.customerId), show: (v) => sites.data!.some((x) => x.customerId === v.customerId), hint: 'Cihazın durduğu şube. Servis kaydı açılınca teknisyen bu şubenin adresini görür.' },
    { name: 'brand', label: 'Marka', required: true, half: true }, { name: 'model', label: 'Model', required: true, half: true },
    { name: 'serialNo', label: 'Seri no', required: true, half: true }, { name: 'location', label: 'Bulunduğu yer', half: true, hint: 'Örn. 2. kat muhasebe' },
    { name: 'color', label: 'Renkli baskı yapıyor', type: 'check' },
    ...(fixed ? [] : [
      { name: 'where', label: 'Cihaz nereden?', type: 'select' as const, section: 'Nereden', options: WHERE.filter(([k]) => k !== 'RETURNED').map(([value, label]) => ({ value, label: value === 'RENTED' ? 'Bizden kiraladı (cihaz bizim)' : label })) },
      ...(stok ? [{ name: 'rentProductId', label: 'Stoğumuzdan şimdi mi veriliyor?', type: 'pick' as const, show: (v: Record<string, unknown>) => v.where === 'RENTED', pick: (products.data ?? []).filter((x) => x.stockQty > 0).map((x) => ({ id: x.id, label: x.label, hint: `stokta ${num(x.stockQty)} ${x.unit}` })),
        hint: 'Seçerseniz ürün stoktan 1 adet düşer. Daha önce kiraya verilmiş cihazı kaydediyorsanız boş bırakın; stok değişmez.' }] : []),
      ...(satis ? [{ name: 'saleId', label: 'Hangi satışla?', type: 'pick' as const, show: (v: Record<string, unknown>) => v.where === 'SOLD', pick: (v: Record<string, unknown>) => (sales.data ?? []).filter((x) => x.customerId === v.customerId).map((x) => ({ id: x.id, label: `${x.no}, ${day(x.orderDate)}` })),
        hint: 'İsteğe bağlı. Satış kaydı programda varsa seçin.' }] : []),
      { name: 'boughtFrom', label: 'Nereden aldı?', type: 'pick' as const, create: 'Yeni ad', show: (v: Record<string, unknown>) => v.where === 'OTHER', pick: sellers.data.map((x) => ({ id: x, label: x })), hint: 'İsteğe bağlı: cihazı satan firma. Bir kez yazılır, sonra listeden seçilir.' },
    ]),
    { name: 'warrantyUntil', label: 'Garanti bitişi', type: 'date', section: 'Garanti ve bakım' },
    { name: 'maintenanceMonths', label: 'Kaç ayda bir bakım?', type: 'int', half: true, hint: 'Boşsa takip edilmez.' }, { name: 'nextMaintenanceOn', label: 'Sonraki bakım', type: 'date', half: true }, { name: 'active', label: 'Aktif', type: 'check' },
  ];
  return <FormPage title={device ? 'Cihazı düzenle' : 'Yeni müşteri cihazı'} fields={fields} initial={device ? { ...device, where: whereOf(device) } : { customerId, active: true, where: '', ...prefill }} busy={send.isPending} onClose={onClose}
    onSubmit={({ where, boughtFrom, ...v }) => send.mutate({ path: device ? `/devices/${device.id}` : '/devices', method: device ? 'PUT' : 'POST', body: { ...v, siteId: v.siteId ?? null,
      ...(fixed ? { ownership: null, origin: null } : { ownership: where === 'RENTED' ? 'RENTED' : 'CUSTOMER', origin: where === 'SOLD' || where === 'OTHER' ? where : null, boughtFrom: where === 'OTHER' && boughtFrom ? String(boughtFrom).replace(/^new:/, '') : null,
        saleId: where === 'SOLD' ? v.saleId ?? null : null, rentProductId: where === 'RENTED' ? v.rentProductId ?? null : null }) } }, { onSuccess: onSaved })} />;
}

interface Stats { failures: number; lastFailure: string | null; avgDays: number | null; expectedNext: string | null }
export function DevicePage({ me }: { me: Me }) {
  const { id } = useParams();
  const q = useGet<Device>(`/devices/${id}`);
  const readings = useGet<Reading[]>(`/devices/${id}/readings`);
  const tickets = useGet<TicketRow[]>(`/tickets?deviceId=${id}`);
  const stats = useGet<Stats>(`/tickets/device-stats/${id}`);
  const [sub, open] = useSub();
  const send = useSend('Sayaç kaydedildi');
  const d = q.data;
  if (!d) return <Page title="Müşteri cihazı" back="/cihazlar"><Loaded q={q}>{() => null}</Loaded></Page>;
  if (sub === 'duzenle') return <DeviceForm device={d} onClose={() => open(null)} onSaved={() => open(null)} />;
  if (sub === 'sayac')
    return <FormPage title="Sayaç oku" sub={`${d.brand} ${d.model}, ${d.serialNo}`} busy={send.isPending} onClose={() => open(null)} initial={{ readOn: today() }}
      fields={[{ name: 'bw', label: 'Siyah/beyaz sayaç', type: 'int', required: true }, ...(d.color ? [{ name: 'color', label: 'Renkli sayaç', type: 'int' as const, required: true }] : []), { name: 'readOn', label: 'Okuma tarihi', type: 'date', required: true }]}
      onSubmit={(v) => send.mutate({ path: `/devices/${d.id}/readings`, body: { ...v, color: v.color ?? 0 } }, { onSuccess: () => open(null) })} />;
  const r = readings.data ?? [];
  const usage = r.slice(0, -1).map((x, i) => ({ label: day(x.readOn).replace(/ \d{4}$/, ''), title: `${day(r[i + 1].readOn)} – ${day(x.readOn)}`, values: { bw: x.bw - r[i + 1].bw, c: x.color - r[i + 1].color } })).slice(0, 12).reverse();
  return (
    <Page title={`${d.brand} ${d.model}`} sub={`${d.serialNo}, ${d.customerTitle}`} back="/cihazlar" action={<><button className="btn small" onClick={() => open('duzenle')}>Düzenle</button>{me.modules.includes('satis') && <Link className="btn small" to={`/sozlesmeler?cihaz=${d.id}`}>Sözleşme</Link>}<button className="btn small" onClick={() => open('sayac')}>Sayaç oku</button><Link className="btn small primary" to={`/servis/yeni?musteri=${d.customerId}&cihaz=${d.id}`}>Servis aç</Link></>}>
      <div className="stats">
        <Stat label="Nereden" value={whereName(d)} hint={d.ownership === 'RENTED' ? (d.productId ? 'Cihaz bizim, stoktan kiraya verildi' : 'Cihaz bizim') : d.boughtFrom ?? undefined} /><Stat label="Son sayaç" value={r[0] ? num(r[0].bw) : '–'} hint={r[0] && day(r[0].readOn)} /><Stat label="Arıza sayısı" value={stats.data?.failures ?? '–'} />
        <Stat label="Arızalar arası ortalama" value={stats.data?.avgDays != null ? `${stats.data.avgDays} gün` : '–'} hint={stats.data?.expectedNext && `Sonraki yaklaşık ${day(stats.data.expectedNext)}`} />
        <Stat label="Sonraki bakım" value={day(d.nextMaintenanceOn)} alert={!!d.nextMaintenanceOn && d.nextMaintenanceOn <= today()} />
      </div>
      <div className="grid main">
        <div className="stack">
          <Card title="Bilgiler"><Row to={`/musteriler/${d.customerId}`} title={d.customerTitle} sub="Müşteri kartını aç" /><Facts items={[['Müşteri şubesi', d.siteName], ['Yeri', d.location], ['Nereden', whereName(d)], ['Alındığı yer', d.boughtFrom], ['Satış', d.saleId && me.modules.includes('satis') && <Link className="link-plain" to={`/satislar/${d.saleId}`}>{d.saleNo}</Link>], ['Garanti bitişi', day(d.warrantyUntil)], ['Baskı', d.color ? 'Renkli' : 'Siyah/beyaz']]} /></Card>
          {usage.length > 0 && <Card title="Kopya kullanımı" sub="İki okuma arasındaki kullanım"><Chart series={[{ key: 'bw', name: 'Siyah/beyaz', color: seriesColor(0) }, ...(d.color ? [{ key: 'c', name: 'Renkli', color: seriesColor(1) }] : [])]} data={usage} /></Card>}
          <Loaded q={tickets}>{(t) => <TicketTable rows={t} hideCustomer />}</Loaded>
          <Card title="Sayaç okumaları">{r.length ? r.slice(0, 12).map((x) => <Row key={x.id} title={day(x.readOn)} sub={x.createdBy} right={<>{num(x.bw)}{d.color && <small>Renkli {num(x.color)}</small>}</>} />) : <p className="muted">Okuma yok.</p>}</Card>
          <ExtraCard entity="DEVICE" id={d.id} />
          {d.ownership === 'RENTED' && d.productId && <div className="actions"><ConfirmButton className="btn" label="Kiradan döndü, stoğa al" confirm="Stoğa al" question="Cihaz stoğa 1 adet olarak geri girecek ve bu cihaz kartı pasife alınacak. Geçmişi silinmez." onConfirm={() => send.mutate({ path: `/devices/${d.id}/return-rental` })} /></div>}
        </div>
        <RecordSide entity="DEVICE" id={d.id} />
      </div>
    </Page>
  );
}
