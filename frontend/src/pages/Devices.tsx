import { useState } from 'react';
import { FilterBox } from '../filter';
import { Link, useNavigate, useParams, useSearchParams } from 'react-router-dom';
import { type Device, type Me, type Option, type Reading, type TicketRow, useGet, useSend } from '../api';
import { Chart, seriesColor } from '../charts';
import { day, fold, num, today } from '../format';
import { Card, Facts, type FieldSpec, FormPage, Loaded, Page, Row, Stat, Table, useSub } from '../ui';
import { ExtraCard } from './Extra';
import { TicketTable } from './Tickets';
import { RecordPanel } from './Collab';

const warranty = (d: Device) => !!d.warrantyUntil && d.warrantyUntil >= today();

export function Devices() {
  const [q, setQ] = useState('');
  const [f, setF] = useState('');
  const list = useGet<Device[]>('/devices');
  const rows = (list.data ?? []).filter((d) => (f === 'pasif' ? !d.active : d.active) && (f !== 'garanti' || warranty(d)) && (f !== 'bakim' || (!!d.nextMaintenanceOn && d.nextMaintenanceOn <= today()))
    && fold(`${d.brand} ${d.model} ${d.serialNo} ${d.location ?? ''} ${d.customerTitle}`).includes(fold(q)));
  return (
    <Page title="Cihazlar" action={<Link className="btn primary small" to="/cihazlar/yeni">Yeni cihaz</Link>}>
      <FilterBox q={q} onQ={setQ} placeholder="Seri no, model, müşteri ara" groups={[{ label: 'Durum', value: f, onChange: setF, options: [['', 'Tüm cihazlar'], ['garanti', 'Garantisi sürenler'], ['bakim', 'Bakımı gelenler'], ['pasif', 'Pasif']] }]} />
      <Loaded q={list}>{() => <DeviceTable rows={rows} csv="cihazlar" />}</Loaded>
    </Page>
  );
}

export const DeviceTable = ({ rows, hideCustomer, csv }: { rows: Device[]; hideCustomer?: boolean; csv?: string }) => (
  <Table rows={rows} rowKey={(d) => d.id} to={(d) => `/cihazlar/${d.id}`} faded={(d) => !d.active} csv={csv} empty="Cihaz yok."
    columns={[
      { head: 'Cihaz', cell: (d) => `${d.brand} ${d.model}`, text: (d) => `${d.brand} ${d.model}`, sort: (d) => `${d.brand} ${d.model}` }, { head: 'Seri no', cell: (d) => d.serialNo, text: (d) => d.serialNo, sort: (d) => d.serialNo },
      ...(hideCustomer ? [] : [{ head: 'Müşteri', cell: (d: Device) => d.customerTitle, text: (d: Device) => d.customerTitle, sort: (d: Device) => d.customerTitle }]),
      { head: 'Yeri', cell: (d) => d.location, text: (d) => d.location ?? '' }, { head: 'Sonraki bakım', cell: (d) => (d.nextMaintenanceOn ? <span className={d.nextMaintenanceOn <= today() ? 'neg' : ''}>{day(d.nextMaintenanceOn)}</span> : '–'), text: (d) => d.nextMaintenanceOn ?? '', sort: (d) => d.nextMaintenanceOn ?? '9' },
      { head: 'Garanti', cell: (d) => (warranty(d) ? <span className="badge green">{day(d.warrantyUntil)}</span> : '–'), text: (d) => d.warrantyUntil ?? '', sort: (d) => d.warrantyUntil ?? '' },
    ]}
    phone={(d) => ({ title: `${d.brand} ${d.model}`, sub: [!hideCustomer && d.customerTitle, d.serialNo, d.location].filter(Boolean).join(', '), right: warranty(d) && <span className="badge green">Garantili</span> })} />
);

export function NewDevice() {
  const [params] = useSearchParams();
  const navigate = useNavigate();
  return <DeviceForm customerId={Number(params.get('musteri')) || undefined} onClose={() => navigate(-1)} onSaved={(d) => navigate(`/cihazlar/${d.id}`, { replace: true })} />;
}

function DeviceForm({ device, customerId, onClose, onSaved }: { device?: Device; customerId?: number; onClose: () => void; onSaved: (d: Device) => void }) {
  const customers = useGet<Option[]>('/lookup/customers');
  const send = useSend<Device>('Cihaz kaydedildi');
  const fields: FieldSpec[] = [
    { name: 'customerId', label: 'Müşteri', type: 'pick', required: true, pick: customers.data ?? [], section: 'Cihaz' },
    { name: 'brand', label: 'Marka', required: true, half: true }, { name: 'model', label: 'Model', required: true, half: true },
    { name: 'serialNo', label: 'Seri no', required: true, half: true }, { name: 'location', label: 'Bulunduğu yer', half: true, hint: 'Örn. 2. kat muhasebe' },
    { name: 'color', label: 'Renkli baskı yapıyor', type: 'check' },
    { name: 'warrantyUntil', label: 'Garanti bitişi', type: 'date', section: 'Garanti ve bakım' },
    { name: 'maintenanceMonths', label: 'Kaç ayda bir bakım?', type: 'int', half: true, hint: 'Boşsa takip edilmez.' }, { name: 'nextMaintenanceOn', label: 'Sonraki bakım', type: 'date', half: true }, { name: 'active', label: 'Aktif', type: 'check' },
  ];
  return <FormPage title={device ? 'Cihazı düzenle' : 'Yeni cihaz'} fields={fields} initial={device ?? { customerId, active: true }} busy={send.isPending} onClose={onClose}
    onSubmit={(v) => send.mutate({ path: device ? `/devices/${device.id}` : '/devices', method: device ? 'PUT' : 'POST', body: v }, { onSuccess: onSaved })} />;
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
  if (!d) return <Page title="Cihaz" back="/cihazlar"><Loaded q={q}>{() => null}</Loaded></Page>;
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
        <Stat label="Son sayaç" value={r[0] ? num(r[0].bw) : '–'} hint={r[0] && day(r[0].readOn)} /><Stat label="Arıza sayısı" value={stats.data?.failures ?? '–'} />
        <Stat label="Arızalar arası ortalama" value={stats.data?.avgDays != null ? `${stats.data.avgDays} gün` : '–'} hint={stats.data?.expectedNext && `Sonraki yaklaşık ${day(stats.data.expectedNext)}`} />
        <Stat label="Sonraki bakım" value={day(d.nextMaintenanceOn)} alert={!!d.nextMaintenanceOn && d.nextMaintenanceOn <= today()} />
      </div>
      <div className="grid main">
        <div className="stack">
          {usage.length > 0 && <Card title="Kopya kullanımı" sub="İki okuma arasındaki kullanım"><Chart series={[{ key: 'bw', name: 'Siyah/beyaz', color: seriesColor(0) }, ...(d.color ? [{ key: 'c', name: 'Renkli', color: seriesColor(1) }] : [])]} data={usage} /></Card>}
          <Loaded q={tickets}>{(t) => <TicketTable rows={t} hideCustomer />}</Loaded>
        </div>
        <div className="stack">
          <Card title="Bilgiler"><Row to={`/musteriler/${d.customerId}`} title={d.customerTitle} sub="Müşteri kartını aç" /><Facts items={[['Yeri', d.location], ['Garanti bitişi', day(d.warrantyUntil)], ['Baskı', d.color ? 'Renkli' : 'Siyah/beyaz']]} /></Card>
          <ExtraCard entity="DEVICE" id={d.id} />
          <RecordPanel entity="DEVICE" id={d.id} />
          <Card title="Sayaç okumaları">{r.length ? r.slice(0, 12).map((x) => <Row key={x.id} title={day(x.readOn)} sub={x.createdBy} right={<>{num(x.bw)}{d.color && <small>Renkli {num(x.color)}</small>}</>} />) : <p className="muted">Okuma yok.</p>}</Card>
        </div>
      </div>
    </Page>
  );
}
