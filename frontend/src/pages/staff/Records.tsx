import { useState } from 'react';
import { useDefs, useGet, useSend } from '../../api';
import { day, today } from '../../format';
import { Card, ConfirmButton, FormPage, Row } from '../../ui';

interface Doc { id: number; personId: number; personName: string; typeId: number; typeName: string; number: string | null; validUntil: string | null; note: string | null; expiring: boolean }
interface Asset { id: number; personId: number; personName: string; name: string; serialNo: string | null; givenOn: string; returnedOn: string | null; note: string | null }
const Expiry = ({ d }: { d: Doc }) => (d.validUntil ? <span className={`badge ${d.validUntil < today() ? 'red' : d.expiring ? 'amber' : 'gray'}`}>{d.validUntil < today() ? 'Süresi doldu' : day(d.validUntil)}</span> : null);

/** Süresi dolan ve dolmak üzere olan belgeler. */
export function ExpiringDocs() {
  const q = useGet<Doc[]>('/hr/documents');
  const rows = (q.data ?? []).filter((d) => d.expiring);
  return rows.length ? <Card title="Süresi dolan belgeler">{rows.map((d) => <Row key={d.id} to={`/calisanlar/${d.personId}?t=ozluk`} title={d.personName} sub={d.typeName} right={<Expiry d={d} />} />)}</Card> : null;
}

export function useRecordForm(personId: number, sub: string | null, close: () => void) {
  const docs = useGet<Doc[]>(`/hr/documents?personId=${personId}`, !!sub && /^(belge|zimmet):/.test(sub));
  const assets = useGet<Asset[]>(`/hr/assets?personId=${personId}`, !!sub && sub.startsWith('zimmet:'));
  const types = useDefs('DOCUMENT_TYPE');
  const send = useSend('Kaydedildi');
  const [kind, id] = (sub ?? '').split(':');
  const run = (path: string, old: { id: number } | undefined, v: object) => send.mutate({ path: old ? `${path}/${old.id}` : path, method: old ? 'PUT' : 'POST', body: { ...v, personId } }, { onSuccess: close });
  const drop = (path: string, label: string) => <div className="actions"><ConfirmButton className="btn danger" label={label} confirm="Sil" question="Kayıt silinsin mi?" onConfirm={() => send.mutate({ path, method: 'DELETE' }, { onSuccess: close })} /></div>;
  if (kind === 'belge' && docs.data && types.ready) {
    const d = docs.data.find((x) => String(x.id) === id);
    return <FormPage title={d ? d.typeName : 'Belge ekle'} busy={send.isPending} onClose={close} initial={d} extra={d && drop(`/hr/documents/${d.id}`, 'Belgeyi sil')} onSubmit={(v) => run('/hr/documents', d, { ...v, typeId: Number(v.typeId) })}
      fields={[{ name: 'typeId', label: 'Belge türü', type: 'select', required: true, options: types.options, hint: 'Listeyi Ayarlar, İnsan kaynakları bölümünden düzenlersiniz.' }, { name: 'number', label: 'Belge no', half: true }, { name: 'validUntil', label: 'Geçerlilik bitişi', type: 'date', half: true, hint: 'Yaklaşınca hatırlatılır.' }, { name: 'note', label: 'Not' }]} />;
  }
  if (kind === 'zimmet' && assets.data) {
    const a = assets.data.find((x) => String(x.id) === id);
    return <FormPage title={a ? a.name : 'Zimmet ver'} busy={send.isPending} onClose={close} initial={a ?? { givenOn: today() }} onSubmit={(v) => run('/hr/assets', a, v)}
      fields={[{ name: 'name', label: 'Ne verildi?', required: true, hint: 'Örn. dizüstü bilgisayar, araç, alet çantası' }, { name: 'serialNo', label: 'Seri no veya plaka' }, { name: 'givenOn', label: 'Veriliş', type: 'date', required: true, half: true }, { name: 'returnedOn', label: 'Geri alınış', type: 'date', half: true }, { name: 'note', label: 'Not' }]} />;
  }
  return null;
}

export function RecordCards({ personId, open }: { personId: number; open: (s: string) => void }) {
  const docs = useGet<Doc[]>(`/hr/documents?personId=${personId}`);
  const assets = useGet<Asset[]>(`/hr/assets?personId=${personId}`);
  const [old, setOld] = useState(false);
  const back = (assets.data ?? []).filter((a) => a.returnedOn);
  return <>
    <Card title="Belgeler" action={<button className="btn small" onClick={() => open('belge:yeni')}>Ekle</button>}>{docs.data?.map((d) => <Row key={d.id} onClick={() => open(`belge:${d.id}`)} title={d.typeName} sub={[d.number, d.note].filter(Boolean).join(', ')} right={<Expiry d={d} />} />)}{!docs.data?.length && <p className="muted">Belge yok.</p>}</Card>
    <Card title="Zimmet" sub="Firmaya ait, çalışanda olanlar" action={<button className="btn small" onClick={() => open('zimmet:yeni')}>Ver</button>}>
      {assets.data?.filter((a) => old || !a.returnedOn).map((a) => <Row key={a.id} onClick={() => open(`zimmet:${a.id}`)} faded={!!a.returnedOn} title={a.name} sub={[a.serialNo, `${day(a.givenOn)} verildi`, a.returnedOn && `${day(a.returnedOn)} geri alındı`, a.note].filter(Boolean).join(', ')} right="›" />)}
      {assets.data?.every((a) => a.returnedOn) && !old && <p className="muted">Üzerinde zimmet yok.</p>}
      {back.length > 0 && <p><button className="btn small quiet" onClick={() => setOld(!old)}>{old ? 'Geri alınanları gizle' : `Geri alınanlar (${back.length})`}</button></p>}
    </Card>
  </>;
}
