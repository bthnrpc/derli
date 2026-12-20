import { useState } from 'react';
import { FilterBox } from '../filter';
import { Link, useNavigate, useParams, useSearchParams } from 'react-router-dom';
import { type BillingPreview, type Contract, type DeviceOption, useDefs, useGet, useSend, useVatRates } from '../api';
import { ExtraCard, useExtraList } from './Extra';
import { addYear, day, fold, money, num, today } from '../format';
import { Card, ConfirmButton, Facts, FormPage, Loaded, Page, Table } from '../ui';
import { RecordSide } from './Collab';

const due = (c: Contract) => { const m = today().slice(0, 7); return c.active && c.startOn.slice(0, 7) <= m && c.endOn.slice(0, 7) >= m && (c.lastPeriod ?? '') < m; };
const soon = (c: Contract) => c.active && (Date.parse(c.endOn) - Date.parse(today())) / 86_400_000 <= 45;

export function Contracts() {
  const [params] = useSearchParams();
  const deviceId = Number(params.get('cihaz')) || null;
  const [q, setQ] = useState('');
  const [f, setF] = useState<'aktif' | 'fatura' | 'biten' | 'pasif'>('aktif');
  const list = useGet<Contract[]>('/contracts');
  const types = useDefs('CONTRACT_TYPE');
  const [type, setType] = useState('');
  const extra = useExtraList('CONTRACT');
  const test = { aktif: (c: Contract) => c.active, fatura: due, biten: soon, pasif: (c: Contract) => !c.active };
  const base = (list.data ?? []).filter((c) => (!deviceId || c.deviceId === deviceId) && (!type || String(c.typeId ?? '') === type) && extra.test(c.id) && fold(`${c.customerTitle} ${c.deviceLabel}`).includes(fold(q)));
  const state = (c: Contract) => (!c.active ? <span className="badge gray">Pasif</span> : due(c) ? <span className="badge amber">Faturalanacak</span> : <span className="badge green">Güncel</span>);
  return (
    <Page title="Sözleşmeler" action={<Link className="btn primary small" to={`/sozlesmeler/yeni${deviceId ? `?cihaz=${deviceId}` : ''}`}>Yeni sözleşme</Link>}>
      <FilterBox q={q} onQ={setQ} placeholder="Müşteri, cihaz, seri no ara" groups={[{ label: 'Durum', value: f, onChange: setF, base: null, options: [['aktif', 'Aktif', base.filter(test.aktif).length], ['fatura', 'Faturalanacak', base.filter(due).length], ['biten', 'Bitmek üzere', base.filter(soon).length], ['pasif', 'Pasif']] }, { label: 'Tür', value: type, onChange: setType, options: [['', 'Tüm türler'], ...types.all.map((d): [string, string] => [String(d.id), d.name])] }, ...extra.groups]} />
      <Loaded q={list}>{() => <Table rows={base.filter(test[f])} rowKey={(c) => c.id} to={(c) => `/sozlesmeler/${c.id}`} csv="sozlesmeler" empty="Bu listede sözleşme yok."
        columns={[{ head: 'Müşteri', cell: (c) => c.customerTitle, text: (c) => c.customerTitle, sort: (c) => c.customerTitle }, { head: 'Tür', cell: (c) => (c.typeId ? types.name(c.typeId) : ''), text: (c) => (c.typeId ? types.name(c.typeId) : ''), sort: (c) => (c.typeId ? types.name(c.typeId) : '') }, { head: 'Cihaz', cell: (c) => c.deviceLabel, text: (c) => c.deviceLabel }, { head: 'Bitiş', cell: (c) => day(c.endOn), text: (c) => day(c.endOn), sort: (c) => c.endOn }, { head: 'Son fatura', cell: (c) => c.lastPeriod ?? '–', text: (c) => c.lastPeriod ?? '' }, { head: 'Dahil S/B', num: true, cell: (c) => num(c.includedBw), text: (c) => c.includedBw }, { head: 'Aylık', num: true, cell: (c) => money(c.monthlyFee), text: (c) => c.monthlyFee, sort: (c) => c.monthlyFee }, { head: 'Durum', cell: state }, ...extra.columns]}
        phone={(c) => ({ title: c.customerTitle, sub: `${c.deviceLabel}, bitiş ${day(c.endOn)}`, right: <>{money(c.monthlyFee)}{state(c)}</> })} />}</Loaded>
    </Page>
  );
}

export function NewContract() {
  const [params] = useSearchParams();
  const navigate = useNavigate();
  const devices = useGet<DeviceOption[]>('/lookup/devices');
  const customers = useGet<{ id: number; label: string }[]>('/lookup/customers');
  const send = useSend<Contract>('Sözleşme kaydedildi');
  const types = useDefs('CONTRACT_TYPE');
  const rates = useVatRates();
  if (!types.ready || !devices.data || !customers.data) return <Page title="Yeni sözleşme" back="/sozlesmeler" narrow><p className="hint">Yükleniyor…</p></Page>;
  return <FormPage title="Yeni sözleşme" sub={<>Türe özel bilgileri sözleşmeyi kaydettikten sonra sayfasındaki Ek bilgiler kartından girersiniz. Cihaz listede yoksa ya da stoğunuzdan kiraya verilecekse önce <Link to="/cihazlar/yeni?sonra=sozlesme"><u>cihazı kaydedin</u></Link>; kaydedince buraya dönersiniz.</>} busy={send.isPending} onClose={() => navigate(-1)}
    initial={{ typeId: types.active[0]?.id, customerId: devices.data.find((d) => d.id === Number(params.get('cihaz')))?.customerId ?? (Number(params.get('musteri')) || null), deviceId: Number(params.get('cihaz')) || null, startOn: today(), endOn: addYear(today()), monthlyFee: 0, includedBw: 0, includedColor: 0, bwPrice: 0, colorPrice: 0, vatRate: 20, startColor: 0, coversLabor: true, coversParts: true }}
    fields={[
      { name: 'typeId', label: 'Sözleşme türü', type: 'select', options: types.active.map((t) => ({ value: String(t.id), label: t.name })), hint: 'Türleri Ayarlar, Teknik servis bölümünden tanımlarsınız.', section: 'Tür, müşteri, cihaz ve süre' }, { name: 'customerId', label: 'Müşteri', type: 'pick', required: true, pick: customers.data }, { name: 'deviceId', label: 'Cihaz', type: 'pick', required: true, pick: (v) => (devices.data ?? []).filter((d) => d.customerId === v.customerId) }, { name: 'startOn', label: 'Başlangıç', type: 'date', required: true, half: true }, { name: 'endOn', label: 'Bitiş', type: 'date', required: true, half: true },
      { name: 'monthlyFee', label: 'Aylık sabit ücret (₺)', type: 'number', required: true, half: true, section: 'Ücret' }, { name: 'vatRate', label: 'KDV oranı', type: 'select', required: true, half: true, options: rates },
      { name: 'includedBw', label: 'Dahil S/B kopya', type: 'int', required: true, half: true }, { name: 'bwPrice', label: 'Aşan S/B (₺/kopya)', type: 'number', required: true, half: true }, { name: 'includedColor', label: 'Dahil renkli kopya', type: 'int', required: true, half: true }, { name: 'colorPrice', label: 'Aşan renkli (₺/kopya)', type: 'number', required: true, half: true },
      { name: 'startBw', label: 'Bugünkü S/B sayaç', type: 'int', required: true, half: true, section: 'Başlangıç sayacı' }, { name: 'startColor', label: 'Bugünkü renkli sayaç', type: 'int', required: true, half: true },
      { name: 'coversLabor', label: 'Servis işçiliği dahil', type: 'check', section: 'Kapsam' }, { name: 'coversParts', label: 'Parça ve toner dahil', type: 'check' },
    ]}
    onSubmit={(v) => send.mutate({ path: '/contracts', body: { ...v, customerId: undefined, typeId: v.typeId ? Number(v.typeId) : null, vatRate: Number(v.vatRate) } }, { onSuccess: (c) => navigate(`/sozlesmeler/${c.id}`, { replace: true }) })} />;
}

export function ContractPage() {
  const { id } = useParams();
  const navigate = useNavigate();
  const send = useSend<{ invoiceId: number }>();
  const list = useGet<Contract[]>('/contracts');
  const preview = useGet<BillingPreview>(`/contracts/${id}/preview`);
  const c = list.data?.find((x) => x.id === Number(id));
  if (!c) return <Page title="Sözleşme" back="/sozlesmeler"><Loaded q={list}>{() => <p className="hint">Sözleşme bulunamadı.</p>}</Loaded></Page>;
  return (
    <Page title={c.customerTitle} sub={c.deviceLabel} back="/sozlesmeler" action={<button className="btn small primary" disabled={!preview.data || preview.isError || send.isPending} onClick={() => send.mutate({ path: `/contracts/${c.id}/bill` }, { onSuccess: (r) => navigate(`/faturalar/${r.invoiceId}`) })}>Fatura taslağı oluştur</button>}>
      <div className="grid main"><div className="stack">
      <div className="grid two">
        <Card title="Sözleşme"><Facts items={[['Süre', `${day(c.startOn)} – ${day(c.endOn)}`], ['Aylık ücret', money(c.monthlyFee)], ['Dahil S/B', `${num(c.includedBw)}, aşan ${num(c.bwPrice)} ₺`], ['Dahil renkli', c.includedColor || c.colorPrice ? `${num(c.includedColor)}, aşan ${num(c.colorPrice)} ₺` : null], ['Kapsam', [c.coversLabor && 'işçilik', c.coversParts && 'parça ve toner'].filter(Boolean).join(', ') || 'yok'], ['Son faturalanan ay', c.lastPeriod]]} /></Card>
        <Card title="Sıradaki fatura">
          {preview.isError ? <p className="muted">{preview.error.message}</p> : preview.data && <><Facts items={[['Dönem', preview.data.period], ['Son sayaç okuması', day(preview.data.readOn)], ['S/B kullanım', `${num(preview.data.bw.used)} (aşan ${num(preview.data.bw.billable)})`], ['Renkli kullanım', preview.data.color.used ? `${num(preview.data.color.used)} (aşan ${num(preview.data.color.billable)})` : null], ['Tutar (KDV hariç)', money(preview.data.net)]]} /><p className="muted">Hesap son okumaya göre yapılır. Okuma eskiyse önce <Link to={`/cihazlar/${c.deviceId}?s=sayac`}><u>yeni sayaç girin</u></Link>.</p></>}
        </Card>
      </div>
      <ExtraCard entity="CONTRACT" id={c.id} />
      <div className="actions">{c.active && <ConfirmButton className="btn danger" label="Sonlandır" question="Sözleşme pasife alınacak. Yeni servisler kapsam dışı sayılır." confirm="Sonlandır" onConfirm={() => send.mutate({ path: `/contracts/${c.id}/deactivate` })} />}</div>
      </div><RecordSide entity="CONTRACT" id={c.id} /></div>
    </Page>
  );
}
