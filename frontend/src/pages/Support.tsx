import { useState } from 'react';
import { useParams, useSearchParams } from 'react-router-dom';
import { useGet, useSend } from '../api';
import { moment } from '../format';
import { Card, ConfirmButton, Facts, type FieldSpec, FormPage, Loaded, Page, Row, Tabs, useSub } from '../ui';

interface Ticket { id: number; tenant: string; firm: string; username: string; fullName: string; email: string | null; kind: 'HATA' | 'SORU' | 'ISTEK'; message: string; page: string | null; browser: string | null;
  status: 'OPEN' | 'ANSWERED' | 'CLOSED'; createdAt: string; updatedAt: string }
interface Reply { id: number; fromUs: boolean; author: string; body: string; createdAt: string }
interface Detail { ticket: Ticket; replies: Reply[] }

const KIND: Record<string, string> = { HATA: 'Hata bildirimi', SORU: 'Soru', ISTEK: 'İstek' };
/** Firmanın gözünden durum: cevap geldiyse yeşil, bekliyorsa sarı. */
const MINE: Record<string, [string, string]> = { OPEN: ['Cevap bekliyor', 'amber'], ANSWERED: ['Cevaplandı', 'green'], CLOSED: ['Kapandı', 'gray'] };
/** Bizim gözümüzden: açık olan bizden cevap bekler. */
const OURS: Record<string, [string, string]> = { OPEN: ['Cevap bekliyor', 'red'], ANSWERED: ['Cevaplandı', 'green'], CLOSED: ['Kapandı', 'gray'] };
const first = (s: string) => (s.length > 90 ? `${s.slice(0, 90)}…` : s);

function Thread({ d, ours }: { d: Detail; ours: boolean }) {
  return (
    <Card title="Yazışma">
      <div className="pad"><p><b>{d.ticket.fullName}</b> <span className="muted">{moment(d.ticket.createdAt)}</span></p><p className="pre">{d.ticket.message}</p></div>
      {d.replies.map((r) => <div key={r.id} className="pad" style={{ borderTop: '1px solid var(--line)', background: r.fromUs !== ours ? 'var(--blue-bg)' : undefined }}>
        <p><b>{r.author}</b> <span className="muted">{moment(r.createdAt)}</span></p><p className="pre">{r.body}</p></div>)}
    </Card>
  );
}

// ---- Firmanın kullanıcısı: Derlip'e yaz

export function DerlipHelp() {
  const q = useGet<Ticket[]>('/support');
  const [sub, open] = useSub();
  const [params] = useSearchParams();
  const send = useSend<Detail>('Talebiniz bize ulaştı');
  if (sub === 'yeni') {
    const fields: FieldSpec[] = [
      { name: 'kind', label: 'Ne için yazıyorsunuz?', type: 'select', required: true, options: [{ value: 'HATA', label: 'Bir şey çalışmıyor ya da yanlış çalışıyor' }, { value: 'SORU', label: 'Nasıl yapılacağını soracağım' }, { value: 'ISTEK', label: 'Bir özellik istiyorum' }] },
      { name: 'message', label: 'Anlatın', type: 'area', required: true, hint: 'Hatada: ne yapmak istediniz, ne oldu, ekranda ne yazdı. Kaydın numarasını (fatura no, servis no) yazarsanız daha hızlı buluruz. Şifre ve kart bilgisi yazmayın.' },
    ];
    return <FormPage title="Derlip'e yaz" sub="Destek ekibimiz okur ve buradan cevaplar" submit="Gönder" busy={send.isPending} onClose={() => open(null)} fields={fields} initial={{ kind: 'HATA' }}
      onSubmit={(v) => send.mutate({ path: '/support', body: { ...v, page: params.get('sayfa'), browser: navigator.userAgent.slice(0, 300) } }, { onSuccess: () => open(null) })} />;
  }
  return (
    <Page title="Derlip'e yaz" sub="Hata bildirin, soru sorun, istekte bulunun" narrow action={<button className="btn small primary" onClick={() => open('yeni')}>Yeni talep</button>}>
      <Loaded q={q}>{(rows) => <Card title="Talepleriniz">
        {rows.map((t) => <Row key={t.id} to={`/yardim/${t.id}`} title={first(t.message)} sub={`${KIND[t.kind]}, ${t.fullName}, ${moment(t.createdAt)}`} right={<span className={`badge ${MINE[t.status][1]}`}>{MINE[t.status][0]}</span>} />)}
        {!rows.length && <p className="muted">Henüz bir talebiniz yok. Bir sorunla karşılaşırsanız ya da bir şeyi nasıl yapacağınızı bulamazsanız "Yeni talep" ile bize yazın; cevabımız burada ve bildirimlerinizde görünür.</p>}
      </Card>}</Loaded>
    </Page>
  );
}

export function DerlipHelpTicket() {
  const { id } = useParams();
  const q = useGet<Detail>(`/support/${id}`);
  const [text, setText] = useState('');
  const send = useSend<Detail>('Gönderildi');
  return (
    <Page title={q.data ? KIND[q.data.ticket.kind] : 'Talep'} sub={q.data ? moment(q.data.ticket.createdAt) : undefined} back="/yardim" narrow action={q.data && <span className={`badge ${MINE[q.data.ticket.status][1]}`}>{MINE[q.data.ticket.status][0]}</span>}>
      <Loaded q={q}>{(d) => <>
        <Thread d={d} ours={false} />
        <Card title="Cevap yazın"><div className="pad field"><textarea rows={4} value={text} maxLength={5000} onChange={(e) => setText(e.target.value)} /></div>
          <div className="actions"><button className="btn primary" disabled={!text.trim() || send.isPending} onClick={() => send.mutate({ path: `/support/${id}/reply`, body: { body: text } }, { onSuccess: () => setText('') })}>Gönder</button></div></Card>
      </>}</Loaded>
    </Page>
  );
}

// ---- Kurulumu işleten: bütün firmaların talepleri

export function SupportInbox() {
  const [status, setStatus] = useState<'OPEN' | 'ANSWERED' | 'CLOSED' | 'ALL'>('OPEN');
  const q = useGet<{ tickets: Ticket[]; open: number }>(`/firms/support?status=${status}`);
  return (
    <Page title="Destek talepleri" sub="Firmaların Derlip'e yazdıkları">
      <Tabs value={status} onChange={setStatus} options={[['OPEN', 'Cevap bekleyen', q.data?.open], ['ANSWERED', 'Cevaplanan'], ['CLOSED', 'Kapanan'], ['ALL', 'Hepsi']]} />
      <Loaded q={q}>{(d) => <Card>
        {d.tickets.map((t) => <Row key={t.id} to={`/firmalar/destek/${t.id}`} title={first(t.message)} sub={`${KIND[t.kind]} · ${t.firm} · ${t.fullName} · ${moment(t.updatedAt)}`} right={<span className={`badge ${OURS[t.status][1]}`}>{OURS[t.status][0]}</span>} />)}
        {!d.tickets.length && <p className="muted">Bu listede talep yok.</p>}
      </Card>}</Loaded>
    </Page>
  );
}

export function SupportTicket() {
  const { id } = useParams();
  const q = useGet<Detail>(`/firms/support/${id}`);
  const [text, setText] = useState('');
  const send = useSend<Detail>('Kaydedildi');
  return (
    <Page title={q.data ? `${KIND[q.data.ticket.kind]}: ${q.data.ticket.firm}` : 'Talep'} sub={q.data?.ticket.fullName} back="/firmalar/destek" narrow action={q.data && <span className={`badge ${OURS[q.data.ticket.status][1]}`}>{OURS[q.data.ticket.status][0]}</span>}>
      <Loaded q={q}>{(d) => <>
        <Card title="Kimden"><Facts items={[['Firma', d.ticket.firm], ['Adresi', d.ticket.tenant === '-' ? null : d.ticket.tenant], ['Yazan', `${d.ticket.fullName} (${d.ticket.username})`], ['E-posta', d.ticket.email], ['Bulunduğu sayfa', d.ticket.page], ['Tarayıcı', d.ticket.browser]]} /></Card>
        <Thread d={d} ours />
        <Card title="Cevabınız" sub="Yazana bildirim düşer; e-postası kayıtlıysa e-posta da gider"><div className="pad field"><textarea rows={5} value={text} maxLength={5000} onChange={(e) => setText(e.target.value)} /></div>
          <div className="actions"><button className="btn primary" disabled={!text.trim() || send.isPending} onClick={() => send.mutate({ path: `/firms/support/${id}/reply`, body: { body: text } }, { onSuccess: () => setText('') })}>Cevapla</button>
            {d.ticket.status !== 'CLOSED' && <ConfirmButton className="btn" label="Kapat" confirm="Kapat" question="Talep kapanır. Firma yeniden yazarsa kendiliğinden açılır." onConfirm={() => send.mutate({ path: `/firms/support/${id}/close` })} />}</div></Card>
      </>}</Loaded>
    </Page>
  );
}
