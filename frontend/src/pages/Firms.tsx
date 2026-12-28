import { useState } from 'react';
import { useNavigate, useParams } from 'react-router-dom';
import { useGet, useSend } from '../api';
import { day, dayOf, moment, num, today } from '../format';
import { Card, Chips, ConfirmButton, Facts, FormPage, Loaded, Page, Stat, Table, useSub } from '../ui';

/** Ortak buluttaki bir firma. status: TRIAL deneme, PAID ücretli, CLOSED kapalı. expired: denemesi bitmiş, yalnız okunur. */
interface Firm { slug: string; name: string; active: boolean; pack: string | null; status: 'TRIAL' | 'PAID' | 'CLOSED'; trialUntil: string | null; expired: boolean;
  contactName: string | null; email: string | null; phone: string | null; createdAt: string | null; lastSeenAt: string | null; note: string | null; aiDaily: number | null; userLimit: number | null }
interface Listing { firms: Firm[]; summary: { trial: number; expired: number; paid: number; closed: number; waiting: number }; trialDays: number }
interface Detail { firm: Firm; usage: { users: number; customers: number; documents: number } }

const left = (f: Firm) => (f.trialUntil ? Math.max(0, Math.round((new Date(f.trialUntil + 'T00:00').getTime() - new Date(today() + 'T00:00').getTime()) / 86_400_000) + 1) : 0);
const State = ({ f }: { f: Firm }) => f.status === 'CLOSED' ? <span className="badge gray">Kapalı</span> : f.status === 'PAID' ? <span className="badge green">Ücretli</span>
  : f.expired ? <span className="badge red">Denemesi bitti</span> : <span className="badge amber">Deneme, {left(f)} gün</span>;

/**
 * Firmalar: ortak buluta kaydolan firmaların yönetimi. Kayıt onay beklemez; denetim buradadır: kim kaydoldu, ne zaman girdi,
 * denemesi ne zaman bitiyor. Yalnızca ana adresteki yönetici görür.
 */
export function Firms() {
  const q = useGet<Listing>('/firms');
  const legal = useGet<{ terms: string | null; privacy: string | null; email: string | null; phone: string | null }>('/public/legal');
  const [sub, open] = useSub();
  const save = useSend('Metinler kaydedildi');
  const domain = useGet<{ domain: string }>('/signup/info').data?.domain ?? '';
  const [f, setF] = useState<'hepsi' | 'deneme' | 'biten' | 'ucretli' | 'kapali'>('hepsi');
  const s = q.data?.summary;
  const rows = (q.data?.firms ?? []).filter((x) => f === 'hepsi' || (f === 'deneme' && x.status === 'TRIAL' && !x.expired) || (f === 'biten' && x.expired) || (f === 'ucretli' && x.status === 'PAID') || (f === 'kapali' && x.status === 'CLOSED'));
  if (sub === 'metin') return <FormPage title="Tanıtım sayfası bilgileri" busy={save.isPending} onClose={() => open(null)} initial={{ terms: legal.data?.terms, privacy: legal.data?.privacy, email: legal.data?.email, phone: legal.data?.phone }}
    fields={[{ name: 'email', label: 'İletişim e-postası' }, { name: 'phone', label: 'İletişim telefonu' }, { name: 'terms', label: 'Kullanım koşulları', type: 'area' }, { name: 'privacy', label: 'Kişisel verilerin korunması (aydınlatma metni)', type: 'area' }]}
    extra={<p className="muted">Bu metinler tanıtım sayfasının altında ve kayıt formunda görünür; dolu olan için kayıtta onay kutusu çıkar. Boş bırakılan gösterilmez. Hukuki metindir: yayımlamadan önce bir hukukçuya gösterin.</p>}
    onSubmit={(v) => save.mutate({ path: '/firms/legal', method: 'PUT', body: v }, { onSuccess: () => open(null) })} />;
  return (
    <Page title="Firmalar" action={<button className="btn small" onClick={() => open('metin')}>Tanıtım sayfası bilgileri{legal.data && !legal.data.terms && !legal.data.privacy ? ' (koşul metinleri boş)' : ''}</button>} sub={`Yeni firma ${q.data?.trialDays ?? 10} günlük deneme olarak açılır; süresi bitince yalnız okunur olur`}>
      <div className="stats"><Stat label="Deneme" value={num(s?.trial ?? 0)} /><Stat label="Denemesi biten" value={num(s?.expired ?? 0)} alert={(s?.expired ?? 0) > 0} hint="Aranacaklar" /><Stat label="Ücretli" value={num(s?.paid ?? 0)} /><Stat label="E-posta bekleyen" value={num(s?.waiting ?? 0)} hint="Kaydı başlatıp bağlantıya tıklamayanlar" /></div>
      <div className="pad"><Chips value={f} onChange={(v) => setF(v as typeof f)} options={[['hepsi', 'Tümü'], ['deneme', 'Deneme'], ['biten', 'Denemesi biten'], ['ucretli', 'Ücretli'], ['kapali', 'Kapalı']]} /></div>
      <Loaded q={q}>{() => <Table rows={rows} rowKey={(x) => x.slug} to={(x) => `/firmalar/${x.slug}`} csv="firmalar" empty="Bu durumda firma yok."
        columns={[{ head: 'Firma', cell: (x) => <>{x.name}<small>{x.slug}.{domain}</small></>, text: (x) => x.name, sort: (x) => x.name },
          { head: 'İlgili', cell: (x) => <>{x.contactName ?? ''}<small>{[x.email, x.phone].filter(Boolean).join(', ')}</small></>, text: (x) => [x.contactName, x.email, x.phone].filter(Boolean).join(' ') },
          { head: 'Durum', cell: (x) => <State f={x} />, text: (x) => x.status, sort: (x) => x.status },
          { head: 'Deneme bitişi', cell: (x) => (x.status === 'TRIAL' ? day(x.trialUntil) : ''), text: (x) => x.trialUntil ?? '', sort: (x) => x.trialUntil ?? '' },
          { head: 'Kayıt', cell: (x) => (x.createdAt ? dayOf(x.createdAt) : ''), text: (x) => x.createdAt ?? '', sort: (x) => x.createdAt ?? '' },
          { head: 'Son giriş', cell: (x) => (x.lastSeenAt ? moment(x.lastSeenAt) : 'Hiç girmedi'), text: (x) => x.lastSeenAt ?? '', sort: (x) => x.lastSeenAt ?? '' }]}
        phone={(x) => ({ title: x.name, sub: [x.contactName, x.phone, x.lastSeenAt ? `son giriş ${moment(x.lastSeenAt)}` : 'hiç girmedi'].filter(Boolean).join(', '), right: <State f={x} /> })} />}</Loaded>
    </Page>
  );
}

export function FirmPage() {
  const { slug } = useParams();
  const navigate = useNavigate();
  const q = useGet<Detail>(`/firms/${slug}`);
  const domain = useGet<{ domain: string }>('/signup/info').data?.domain ?? '';
  const [sub, open] = useSub();
  const send = useSend<Detail>('Kaydedildi');
  const d = q.data;
  if (!d) return <Page title="Firma" back="/firmalar"><Loaded q={q}>{() => null}</Loaded></Page>;
  const f = d.firm;
  const put = (body: { status: Firm['status']; trialUntil?: string | null; note?: string | null; aiDaily?: number | null; userLimit?: number | null }) => send.mutate({ path: `/firms/${f.slug}`, method: 'PUT', body: { note: f.note, aiDaily: f.aiDaily, userLimit: f.userLimit, trialUntil: f.trialUntil, ...body } }, { onSuccess: () => open(null) });
  if (sub === 'uzat') return <FormPage title="Deneme süresi" sub={f.name} busy={send.isPending} onClose={() => open(null)} initial={{ trialUntil: f.trialUntil && !f.expired ? f.trialUntil : null }}
    fields={[{ name: 'trialUntil', label: 'Deneme bitişi', type: 'date', required: true, hint: 'Bu günün sonuna kadar firma her şeyi kullanır; ertesi gün yalnız okunur olur.' }]}
    onSubmit={(v) => put({ status: 'TRIAL', trialUntil: v.trialUntil })} />;
  if (sub === 'not') return <FormPage title="Not" sub={f.name} busy={send.isPending} onClose={() => open(null)} initial={{ note: f.note }}
    fields={[{ name: 'note', label: 'Not', type: 'area', hint: 'Yalnızca siz görürsünüz: kiminle görüşüldü, ne konuşuldu, ne zaman aranacak.' }]}
    onSubmit={(v) => put({ status: f.status, trialUntil: f.trialUntil, note: v.note })} />;
  if (sub === 'paket') return <FormPage title="Paket sınırları" sub={f.name} busy={send.isPending} onClose={() => open(null)} initial={{ userLimit: f.userLimit, aiDaily: f.aiDaily }}
    fields={[{ name: 'userLimit', label: 'Kullanıcı sayısı', type: 'int', hint: 'Firmanın paketindeki etkin kullanıcı sayısı. Dolunca yeni kullanıcı açılamaz; var olanlar çalışmaya devam eder. Boş bırakılırsa sınır yoktur.' },
      { name: 'aiDaily', label: 'Günlük yapay zekâ soru hakkı', type: 'int', hint: 'Kurulumun anahtarıyla bir günde sorulabilecek soru sayısı. Boş bırakılırsa kurulumun varsayılanı geçerlidir. Ek hak satın alan firmaya buradan verilir. Kendi anahtarını giren firmada sınır uygulanmaz.' }]}
    onSubmit={(v) => put({ status: f.status, userLimit: v.userLimit === '' || v.userLimit == null ? null : Number(v.userLimit), aiDaily: v.aiDaily === '' || v.aiDaily == null ? null : Number(v.aiDaily) })} />;
  if (sub === 'sil') return <FormPage title="Firmayı kalıcı olarak sil" sub={f.name} submit="Kalıcı olarak sil" busy={send.isPending} onClose={() => open(null)}
    fields={[{ name: 'confirm', label: `Onaylamak için firmanın adresini yazın: ${f.slug}`, required: true }]}
    extra={<p className="notice">Firmanın veritabanı ve yüklediği dosyalar silinir. Bu işlem geri alınamaz. Gerekiyorsa önce yedek alın.</p>}
    onSubmit={(v) => send.mutate({ path: `/firms/${f.slug}?confirm=${encodeURIComponent(String(v.confirm ?? ''))}`, method: 'DELETE' }, { onSuccess: () => navigate('/firmalar', { replace: true }) })} />;
  return (
    <Page title={f.name} sub={`${f.slug}.${domain}`} back="/firmalar" action={<>
      <State f={f} />
      {f.status !== 'CLOSED' && <button className="btn small" onClick={() => open('uzat')}>{f.status === 'TRIAL' ? 'Denemeyi uzat' : 'Denemeye al'}</button>}
      {f.status === 'TRIAL' && <ConfirmButton className="btn small primary" label="Ücretliye al" confirm="Ücretliye al" disabled={send.isPending} question={`${f.name} süresiz kullanıma açılacak. Ücreti ve faturayı ayrıca siz takip edersiniz.`} onConfirm={() => put({ status: 'PAID' })} />}
      {f.status === 'CLOSED' && <ConfirmButton className="btn small primary" label="Yeniden aç" confirm="Aç" disabled={send.isPending} question={`${f.name} yeniden açılacak; kayıtları olduğu gibi duruyor.`} onConfirm={() => put({ status: 'PAID' })} />}
    </>}>
      <div className="stats"><Stat label="Kullanıcı" value={num(d.usage.users)} /><Stat label="Müşteri" value={num(d.usage.customers)} /><Stat label="Belge" value={num(d.usage.documents)} hint="Satış, fatura ve servis kaydı" /></div>
      <div className="stack" style={{ maxWidth: 760 }}>
        <Card title="Bilgiler">
          <Facts items={[['İlgili kişi', f.contactName], ['E-posta', f.email && <a className="link-plain" href={`mailto:${f.email}`}>{f.email}</a>], ['Telefon', f.phone && <a className="link-plain" href={`tel:${f.phone.replace(/[^\d+]/g, '')}`}>{f.phone}</a>],
            ['Kayıt', f.createdAt && moment(f.createdAt)], ['Son giriş', f.lastSeenAt ? moment(f.lastSeenAt) : 'Hiç girmedi'], ['Deneme bitişi', f.status === 'TRIAL' ? day(f.trialUntil) : null], ['Sektör paketi', f.pack]]} />
        </Card>
        <Card title="Paket sınırları" action={<button className="btn small" onClick={() => open('paket')}>Değiştir</button>}>
          <Facts items={[['Kullanıcı sayısı', f.userLimit != null ? `${num(d.usage.users)} / ${num(f.userLimit)}` : 'Sınır yok'], ['Günlük yapay zekâ soru hakkı', f.aiDaily != null ? num(f.aiDaily) : 'Kurulumun varsayılanı']]} />
        </Card>
        <Card title="Not" action={<button className="btn small" onClick={() => open('not')}>{f.note ? 'Düzenle' : 'Not yaz'}</button>}>
          {f.note ? <p className="pad pre">{f.note}</p> : <p className="muted">Not yok.</p>}
        </Card>
        <div className="actions">
          {f.status !== 'CLOSED' && <ConfirmButton className="btn danger" label="Firmayı kapat" confirm="Kapat" disabled={send.isPending} question={`${f.name} kapatılacak: adresi çalışmaz, kimse giremez. Kayıtları silinmez, istediğinizde yeniden açarsınız.`} onConfirm={() => put({ status: 'CLOSED' })} />}
          {f.status === 'CLOSED' && <button className="btn danger" onClick={() => open('sil')}>Kalıcı olarak sil</button>}
        </div>
      </div>
    </Page>
  );
}
