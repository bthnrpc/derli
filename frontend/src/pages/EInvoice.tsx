import { Link } from 'react-router-dom';
import { type Invoice, useGet, useSend } from '../api';
import { moment } from '../format';
import { Card, ConfirmButton, Facts } from '../ui';

interface State { provider: string | null; test: boolean; officialNo: string | null; profile: string | null; status: string | null; message: string | null; sentAt: string | null; missing: string[] }
const STATUS: Record<string, [string, string]> = { READY: ['Gönderilmedi', 'gray'], SENDING: ['Sonuç bekleniyor', 'amber'], SENT: ['Gönderildi', 'green'], ACCEPTED: ['Kabul edildi', 'green'], FAILED: ['Reddedildi', 'red'], REVOKED: ['Entegratörde iptal', 'gray'] };

export function EInvoiceCard({ i }: { i: Invoice }) {
  const q = useGet<State>(`/einvoice/${i.id}`, i.status !== 'DRAFT');
  const send = useSend('e-Fatura güncellendi');
  const s = q.data;
  if (i.status === 'DRAFT' || !s || (i.status === 'CANCELLED' && !s.status)) return null;
  const act = (x: string) => send.mutate({ path: `/einvoice/${i.id}/${x}` });
  const can = i.status === 'ISSUED' && (!s.status || s.status === 'READY' || s.status === 'FAILED');
  return (
    <Card title="e-Fatura" action={s.status && <span className={`badge ${STATUS[s.status][1]}`}>{STATUS[s.status][0]}</span>}>
      <Facts items={[['Resmî no', s.officialNo], ['Belge', s.profile && (s.profile === 'EARSIVFATURA' ? 'e-Arşiv' : 'e-Fatura')], ['Gönderim', s.sentAt && moment(s.sentAt)], ['Entegratör', s.provider ? `${s.provider}${s.test ? ' (deneme ortamı)' : ''}` : 'Bağlı değil']]} />
      {s.message && <p className="form-error">{s.message}</p>}
      {s.missing.length > 0 && i.status === 'ISSUED' ? <p>Hazırlamak için eksik: <b>{s.missing.join(', ')}</b>. <Link to={`/musteriler/${i.customerId}?s=duzenle`}><u>Müşteriyi düzenle</u></Link></p> : (
        <div className="actions">
          {can && s.provider && <ConfirmButton className="btn primary" label="GİB'e gönder" confirm="Gönder" disabled={send.isPending} question={`Fatura ${s.provider} üzerinden ${s.test ? 'deneme ortamına' : 'GİB\'e resmî olarak'} gönderilecek.`} onConfirm={() => act('send')} />}
          {i.status === 'ISSUED' && <a className="btn" href={`/api/einvoice/${i.id}/xml`} download>XML indir</a>}
          {s.provider && (s.status === 'SENT' || s.status === 'ACCEPTED') && <button className="btn" disabled={send.isPending} onClick={() => act('refresh')}>Durumu sor</button>}
          {s.status === 'SENDING' && <><ConfirmButton label="Gitmiş" confirm="Gitti" question="Entegratörünüzün ekranında bu fatura görünüyorsa onaylayın." onConfirm={() => act('resolve/true')} /><ConfirmButton label="Gitmemiş" confirm="Gitmedi" question="Entegratörünüzün ekranında bu faturanın olmadığından emin misiniz? Yeniden gönderilebilir hale gelecek." onConfirm={() => act('resolve/false')} /></>}
          {(s.status === 'SENT' || s.status === 'ACCEPTED') && <ConfirmButton className="btn quiet" label="Entegratörde iptal ettim" confirm="İşaretle" question="Yalnızca entegratörünüzün ekranında iptal ettiyseniz işaretleyin. Bundan sonra fatura burada da iptal edilebilir." onConfirm={() => act('revoke')} />}
        </div>
      )}
      {!s.provider && <p className="muted">Doğrudan gönderim için entegratör hesabı bağlanmalı. O zamana kadar XML dosyasını entegratörünüzün ekranından yükleyebilirsiniz.</p>}
    </Card>
  );
}
