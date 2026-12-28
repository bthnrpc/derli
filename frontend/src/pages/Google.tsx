import { useState } from 'react';
import { Link, useSearchParams } from 'react-router-dom';
import { useGet, useSend } from '../api';
import { toast } from '../toast';
import { day, moment, num } from '../format';
import { Card, ConfirmButton, Facts, type FieldSpec, FormPage, Loaded, Page, Row, Stat, Tabs, useSub } from '../ui';

interface Status { reviewUrl: string | null; ready: boolean; connected: boolean; locationTitle: string | null; connectedBy: string | null; lastSync: string | null; reviews: number; unanswered: number; average: number | null }
interface Place { account: string; location: string; title: string; address: string; reviewUrl: string }
interface Review { id: number; reviewer: string; stars: number; comment: string | null; createdAt: string; reply: string | null; replyAt: string | null }
interface Post { name: string; summary: string; type: string; state: string; url: string; createdAt: string; button: string; link: string }
interface Performance { from: string; to: string; metrics: { key: string; name: string; value: number }[]; keywords: { keyword: string; value: number; below: boolean }[] }
interface Info { title: string; phone: string; website: string; description: string; address: string; status: string; mapsUrl: string; hours: string[] }

const OAUTH: Record<string, [string, boolean]> = { tamam: ['Google hesabı bağlandı. Şimdi yöneteceğiniz profili seçin.', false], red: ['Bağlantı tamamlanmadı. Yeniden deneyin.', true],
  yenileme: ['Google kalıcı izin vermedi. Google hesabınızın güvenlik ayarlarından Derlip\'in iznini kaldırıp yeniden bağlayın.', true] };
const POST_STATE: Record<string, [string, string]> = { LIVE: ['Yayında', 'green'], PROCESSING: ['İşleniyor', 'amber'], REJECTED: ['Reddedildi', 'red'], SCHEDULED: ['Zamanlandı', 'blue'] };
const BUTTONS = [['', 'Düğme olmasın'], ['LEARN_MORE', 'Daha fazla bilgi'], ['CALL', 'Ara'], ['ORDER', 'Sipariş ver'], ['BOOK', 'Randevu al'], ['SHOP', 'Alışveriş yap'], ['SIGN_UP', 'Kaydol']];
const stars = (n: number) => '★★★★★'.slice(0, n) + '☆☆☆☆☆'.slice(0, 5 - n);

export function GoogleSettings() {
  const q = useGet<Status>('/google');
  const [sub, open] = useSub();
  const [params] = useSearchParams();
  const [tab, setTab] = useState<'yorum' | 'gonderi' | 'istatistik' | 'bilgi'>('yorum');
  const send = useSend<Status>('Kaydedildi');
  const s = q.data;
  const oauth = params.get('oauth');

  if (s && sub === 'baglanti') return <FormPage title="Yorum bağlantısı" sub="Müşterinin yorum yazacağı sayfa" busy={send.isPending} onClose={() => open(null)} initial={{ reviewUrl: s.reviewUrl ?? '' }}
    fields={[{ name: 'reviewUrl', label: 'Google yorum bağlantınız', hint: 'Google İşletme Profili\'nizde "Yorumları oku" > "Daha fazla yorum al" > paylaş simgesinden kopyalayın. https://g.page/r/.../review biçimindedir.' }]}
    onSubmit={(v) => send.mutate({ path: '/google/review-url', method: 'PUT', body: v }, { onSuccess: () => open(null) })} />;
  if (s && sub === 'profil') return <Places onClose={() => open(null)} />;
  if (s && sub === 'gonderi') return <PostForm onClose={() => open(null)} />;
  if (s && sub === 'bilgi') return <InfoForm onClose={() => open(null)} />;
  if (s && sub?.startsWith('cevap:')) return <ReplyForm id={Number(sub.slice(6))} onClose={() => open(null)} />;

  return (
    <Page title="Google İşletme Profili" sub="Yorumlar, gönderiler, istatistik ve müşteriden yorum isteme" back="/ayarlar" narrow>
      <Loaded q={q}>{(d) => <>
        {oauth && OAUTH[oauth] && <p className={OAUTH[oauth][1] ? 'form-error' : 'notice'}>{OAUTH[oauth][0]}</p>}
        <Card title="Müşteriden yorum isteme" sub="Google hesabı bağlamadan da çalışır" action={<button className="btn small" onClick={() => open('baglanti')}>{d.reviewUrl ? 'Değiştir' : 'Bağlantıyı gir'}</button>}>
          {d.reviewUrl ? <Facts items={[['Yorum bağlantınız', <a key="u" className="link-plain" href={d.reviewUrl} target="_blank" rel="noreferrer">{d.reviewUrl}</a>]]} /> : <p className="muted">Yorum bağlantınızı girin; sonra otomasyon kuralıyla işi biten müşteriye kendiliğinden gönderilsin.</p>}
          <p className="muted">Ayarlar &gt; Otomasyon &gt; Yeni kural'da hazır kurallar var: "Servis tamamlanınca Google yorumu iste" ve "Fatura kesilince Google yorumu iste". Yazının içindeki {'{yorum}'} bu bağlantıyla dolar. <Link to="/ayarlar/otomasyon"><u>Otomasyona git</u></Link></p>
        </Card>
        <Card title="Google hesabı" sub="Yorumları cevaplamak, gönderi atmak ve istatistikleri görmek için" action={d.connected ? <span className="badge green">Bağlı</span> : undefined}>
          {!d.ready ? <p className="muted">Bu kurulumda Google bağlantısı henüz açılmadı. Google'ın onayı tamamlanınca burada "Google ile bağlan" düğmesi çıkar. O zamana kadar yukarıdaki yorum isteme özelliği çalışır.</p>
            : !d.connected ? <><p>Profilin sahibi ya da yöneticisi olan Google hesabıyla bağlanın. Derlip yalnızca seçtiğiniz profili yönetir.</p><div className="actions"><a className="btn primary" href="/api/google/oauth/start">Google ile bağlan</a></div></>
            : <>
              <Facts items={[['Profil', d.locationTitle ?? 'Seçilmedi'], ['Bağlayan', d.connectedBy], ['Son yorum alımı', d.lastSync && moment(d.lastSync)]]} />
              <div className="actions">
                <button className="btn" onClick={() => open('profil')}>{d.locationTitle ? 'Profili değiştir' : 'Profili seç'}</button>
                <ConfirmButton className="btn danger" label="Bağlantıyı kaldır" confirm="Kaldır" question="Google bağlantısı ve Derlip'e alınmış yorumlar silinir; Google'daki profiliniz ve yorumlarınız olduğu gibi durur." onConfirm={() => send.mutate({ path: '/google', method: 'DELETE' })} />
              </div>
            </>}
        </Card>
        {d.connected && d.locationTitle && <>
          <div className="stats"><Stat label="Ortalama puan" value={d.average != null ? num(d.average) : '-'} /><Stat label="Yorum" value={num(d.reviews)} /><Stat label="Cevap bekleyen" value={num(d.unanswered)} alert={d.unanswered > 0} /></div>
          <Tabs value={tab} onChange={setTab} options={[['yorum', 'Yorumlar'], ['gonderi', 'Gönderiler'], ['istatistik', 'İstatistik'], ['bilgi', 'İşletme bilgileri']]} />
          {tab === 'yorum' && <Reviews onReply={(id) => open(`cevap:${id}`)} />}
          {tab === 'gonderi' && <Posts onNew={() => open('gonderi')} />}
          {tab === 'istatistik' && <Numbers />}
          {tab === 'bilgi' && <InfoCard onEdit={() => open('bilgi')} />}
        </>}
      </>}</Loaded>
    </Page>
  );
}

function Places({ onClose }: { onClose: () => void }) {
  const q = useGet<Place[]>('/google/locations');
  const send = useSend('Profil seçildi');
  return (
    <Page title="Profili seç" sub="Derlip'ten yöneteceğiniz Google İşletme Profili" onBack={onClose} narrow>
      <Loaded q={q}>{(rows) => <Card>
        {rows.map((p) => <Row key={p.account + p.location} title={p.title} sub={p.address} right="Seç ›" onClick={() => send.mutate({ path: '/google/location', method: 'PUT', body: { account: p.account, location: p.location, title: p.title, reviewUrl: p.reviewUrl } }, { onSuccess: onClose })} />)}
        {!rows.length && <p className="muted">Bu Google hesabının yönettiği bir profil bulunamadı. Profilin sahibi ya da yöneticisi olan hesapla bağlandığınızdan emin olun.</p>}
      </Card>}</Loaded>
    </Page>
  );
}

function Reviews({ onReply }: { onReply: (id: number) => void }) {
  const [f, setF] = useState<'hepsi' | 'cevapsiz' | 'dusuk'>('hepsi');
  const q = useGet<Review[]>(`/google/reviews?f=${f}`);
  const fetch = useSend<{ message: string }>();
  const send = useSend('Cevap silindi');
  return (
    <Card title="Yorumlar" action={<button className="btn small primary" disabled={fetch.isPending} onClick={() => fetch.mutate({ path: '/google/reviews/fetch' }, { onSuccess: (r) => toast(r.message) })}>{fetch.isPending ? 'Alınıyor…' : 'Yorumları al'}</button>}>
      <div className="pad"><Tabs value={f} onChange={setF} options={[['hepsi', 'Hepsi'], ['cevapsiz', 'Cevap bekleyen'], ['dusuk', '3 yıldız ve altı']]} /></div>
      {(q.data ?? []).map((r) => <div key={r.id} className="pad" style={{ borderTop: '1px solid var(--line)' }}>
        <p><b>{r.reviewer}</b> <span style={{ color: '#d99a00' }}>{stars(r.stars)}</span> <span className="muted">{day(r.createdAt.slice(0, 10))}</span></p>
        {r.comment ? <p className="pre">{r.comment}</p> : <p className="muted">Yalnızca puan verilmiş.</p>}
        {r.reply && <p className="pre muted" style={{ borderLeft: '3px solid var(--line)', paddingLeft: 10 }}>Cevabınız: {r.reply}</p>}
        <div className="actions">
          <button className="btn small" onClick={() => onReply(r.id)}>{r.reply ? 'Cevabı değiştir' : 'Cevapla'}</button>
          {r.reply && <ConfirmButton className="btn small" label="Cevabı sil" confirm="Sil" question="Cevabınız Google'dan da silinir." onConfirm={() => send.mutate({ path: `/google/reviews/${r.id}/reply`, method: 'DELETE' })} />}
        </div>
      </div>)}
      {q.data && !q.data.length && <p className="muted">{f === 'hepsi' ? 'Henüz yorum alınmadı. "Yorumları al" ile Google\'dan çekin; her sabah kendiliğinden gelmesi için Otomasyon\'da "Google yorumlarını her sabah al" kuralını açın.' : 'Bu süzgeçte yorum yok.'}</p>}
    </Card>
  );
}

function ReplyForm({ id, onClose }: { id: number; onClose: () => void }) {
  const q = useGet<Review[]>('/google/reviews?f=hepsi');
  const send = useSend('Cevap yayınlandı');
  const r = q.data?.find((x) => x.id === id);
  if (!r) return <Page title="Cevapla" onBack={onClose} narrow><Loaded q={q}>{() => <p className="muted">Yorum bulunamadı.</p>}</Loaded></Page>;
  return <FormPage title="Yorumu cevapla" sub={`${r.reviewer}, ${r.stars} yıldız`} submit="Yayınla" busy={send.isPending} onClose={onClose} initial={{ comment: r.reply ?? '' }}
    extra={<p className="notice">{r.comment || 'Yalnızca puan verilmiş.'}</p>}
    fields={[{ name: 'comment', label: 'Cevabınız', type: 'area', required: true, hint: 'Cevabınız Google\'da herkese açık görünür. Kısa, nazik ve çözüm odaklı yazın; kişisel bilgi (telefon, adres, fatura) yazmayın.' }]}
    onSubmit={(v) => send.mutate({ path: `/google/reviews/${id}/reply`, body: v }, { onSuccess: onClose })} />;
}

function Posts({ onNew }: { onNew: () => void }) {
  const q = useGet<Post[]>('/google/posts');
  const send = useSend('Gönderi silindi');
  return (
    <Card title="Gönderiler" sub="Profilinizde görünen duyurular" action={<button className="btn small primary" onClick={onNew}>Yeni gönderi</button>}>
      <Loaded q={q}>{(rows) => <>
        {rows.map((p) => <div key={p.name} className="pad" style={{ borderTop: '1px solid var(--line)' }}>
          <p><span className={`badge ${(POST_STATE[p.state] ?? ['', 'gray'])[1]}`}>{(POST_STATE[p.state] ?? [p.state || 'Bilinmiyor'])[0]}</span> <span className="muted">{p.createdAt && day(p.createdAt.slice(0, 10))}</span></p>
          <p className="pre">{p.summary}</p>
          <div className="actions">
            {p.url && <a className="btn small" data-view href={p.url} target="_blank" rel="noreferrer">Google'da gör</a>}
            <ConfirmButton className="btn small" label="Sil" confirm="Sil" question="Gönderi Google'dan silinir." onConfirm={() => send.mutate({ path: `/google/posts?name=${encodeURIComponent(p.name)}`, method: 'DELETE' })} />
          </div>
        </div>)}
        {!rows.length && <p className="muted">Henüz gönderi yok. Kampanya, yeni ürün ya da duyurularınızı buradan paylaşın.</p>}
      </>}</Loaded>
    </Card>
  );
}

function PostForm({ onClose }: { onClose: () => void }) {
  const send = useSend('Gönderi paylaşıldı');
  const fields: FieldSpec[] = [
    { name: 'summary', label: 'Gönderinin yazısı', type: 'area', required: true, hint: 'En çok 1.500 harf. İlk iki satır en çok görünen kısımdır.' },
    { name: 'button', label: 'Düğme', type: 'select', options: BUTTONS.map(([value, label]) => ({ value, label })) },
    { name: 'link', label: 'Düğmenin açacağı bağlantı', show: (v) => !!v.button && v.button !== 'CALL', hint: 'https:// ile başlamalı.' },
  ];
  return <FormPage title="Yeni gönderi" sub="Google profilinizde yayınlanır" submit="Paylaş" busy={send.isPending} onClose={onClose} fields={fields} initial={{ button: '' }}
    onSubmit={(v) => send.mutate({ path: '/google/posts', body: { summary: v.summary, button: v.button || null, link: v.button && v.button !== 'CALL' ? v.link : null } }, { onSuccess: onClose })} />;
}

function Numbers() {
  const q = useGet<Performance>('/google/performance');
  return (
    <Loaded q={q}>{(p) => <>
      <Card title="Son 30 gün" sub={`${day(p.from)} - ${day(p.to)}. Google sayıları birkaç gün gecikmeyle verir.`}>
        <Facts items={p.metrics.map((m) => [m.name, num(m.value)] as [string, string])} />
      </Card>
      <Card title="Sizi hangi sözlerle buldular" sub="Geçen ay">
        {p.keywords.map((k) => <Row key={k.keyword} title={k.keyword} right={k.below ? `${num(k.value)}'den az` : num(k.value)} />)}
        {!p.keywords.length && <p className="muted">Google henüz arama sözü vermedi.</p>}
      </Card>
    </>}</Loaded>
  );
}

function InfoCard({ onEdit }: { onEdit: () => void }) {
  const q = useGet<Info>('/google/info');
  return (
    <Loaded q={q}>{(i) => <>
      <Card title="Google'da görünen bilgiler" action={<button className="btn small" onClick={onEdit}>Site ve açıklamayı değiştir</button>}>
        <Facts items={[['Ad', i.title], ['Durum', i.status], ['Telefon', i.phone], ['İnternet sitesi', i.website], ['Adres', i.address], ['Açıklama', i.description && <span key="d" className="pre">{i.description}</span>]]} />
        {i.mapsUrl && <div className="actions"><a className="btn" data-view href={i.mapsUrl} target="_blank" rel="noreferrer">Haritada gör</a></div>}
      </Card>
      <Card title="Çalışma saatleri">
        {i.hours.map((h) => <Row key={h} title={h} />)}
        {!i.hours.length && <p className="muted">Çalışma saati girilmemiş.</p>}
        <p className="muted">Telefon, adres ve çalışma saatleri Google'ın kendi ekranından değiştirilir.</p>
      </Card>
    </>}</Loaded>
  );
}

function InfoForm({ onClose }: { onClose: () => void }) {
  const q = useGet<Info>('/google/info');
  const send = useSend('Google\'a gönderildi');
  if (!q.data) return <Page title="İşletme bilgileri" onBack={onClose} narrow><Loaded q={q}>{() => null}</Loaded></Page>;
  return <FormPage title="İşletme bilgileri" sub="Değişiklik Google'ın incelemesinden sonra yayınlanır" busy={send.isPending} onClose={onClose} initial={{ website: q.data.website, description: q.data.description }}
    fields={[{ name: 'website', label: 'İnternet sitesi', hint: 'http:// ya da https:// ile başlamalı.' }, { name: 'description', label: 'İşletme açıklaması', type: 'area', hint: 'En çok 750 harf. Ne iş yaptığınızı, nerede hizmet verdiğinizi yazın; fiyat ve kampanya yazmayın.' }]}
    onSubmit={(v) => send.mutate({ path: '/google/info', method: 'PUT', body: v }, { onSuccess: onClose })} />;
}
