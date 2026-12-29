import { useMemo, useState, type FormEvent } from 'react';
import { Link } from 'react-router-dom';
import { useQueryClient } from '@tanstack/react-query';
import qrcode from 'qrcode-generator';
import { api, useDebounced, useGet, usePage, useSend } from '../api';
import { num } from '../format';

/** Denetim kaydında zaman saniyesine kadar yazılır. */
const stamp = (iso: string) => new Date(iso).toLocaleString('tr-TR', { day: '2-digit', month: '2-digit', year: 'numeric', hour: '2-digit', minute: '2-digit', second: '2-digit' });
import { toast } from '../toast';
import { Card, Chips, ConfirmButton, DateRange, Facts, Loaded, Page, Search, Table, Tabs, useSub } from '../ui';

interface Status { on: boolean; required: boolean; codesLeft: number }
interface Setup { secret: string; uri: string }

/** Şifre sorup bir işlem yapan küçük satır (kapatma, yedek kodları yenileme). */
function AskPassword({ label, onDone, onCancel }: { label: string; onDone: (password: string) => Promise<void>; onCancel: () => void }) {
  const [busy, setBusy] = useState(false);
  const submit = async (e: FormEvent<HTMLFormElement>) => {
    e.preventDefault();
    const password = String(new FormData(e.currentTarget).get('password') ?? '');
    setBusy(true);
    try { await onDone(password); } catch (err) { toast((err as Error).message, true); }
    setBusy(false);
  };
  return (
    <form className="tf-ask" onSubmit={submit}>
      <div className="field"><label htmlFor="tfp">Şifreniz</label><input id="tfp" name="password" type="password" autoComplete="current-password" required autoFocus /></div>
      <div className="tf-row"><button className="btn primary" disabled={busy}>{label}</button><button type="button" className="btn quiet" onClick={onCancel}>Vazgeç</button></div>
    </form>
  );
}

const CodeList = ({ codes }: { codes: string[] }) => (
  <div className="tf-codes">
    <p><b>Yedek kodlarınız.</b> Telefonunuz yanınızda değilken girişte doğrulama kodu yerine bunlardan birini yazarsınız. Her kod bir kez kullanılır. Bu liste bir daha gösterilmez: yazdırın ya da güvenli bir yere not edin.</p>
    <pre>{codes.join('\n')}</pre>
    <button type="button" className="btn small" data-view onClick={() => { void navigator.clipboard?.writeText(codes.join('\n')); toast('Kodlar kopyalandı'); }}>Kopyala</button>
  </div>
);

/**
 * İki adımlı giriş: kullanıcı kendi hesabı için açar. Telefondaki doğrulama uygulaması kare kodu okur, uygulamanın ürettiği ilk kod yazılınca açılır.
 * forced: firma zorunlu tutuyor ve kullanıcı henüz kurmadı; başka hiçbir ekran açılmaz.
 */
export function TwoFactorBody({ forced }: { forced?: boolean }) {
  const client = useQueryClient();
  const q = useGet<Status>('/auth/two-factor');
  const [setup, setSetup] = useState<Setup | null>(null);
  const [codes, setCodes] = useState<string[] | null>(null);
  const [ask, setAsk] = useState<'kapat' | 'kod' | null>(null);
  const [busy, setBusy] = useState(false);
  const qr = useMemo(() => {
    if (!setup) return '';
    const code = qrcode(0, 'M');
    code.addData(setup.uri);
    code.make();
    return code.createDataURL(5, 10);
  }, [setup]);
  const start = async () => {
    setBusy(true);
    try { setSetup(await api<Setup>('/auth/two-factor/start', 'POST', {})); } catch (e) { toast((e as Error).message, true); }
    setBusy(false);
  };
  const confirm = async (e: FormEvent<HTMLFormElement>) => {
    e.preventDefault();
    setBusy(true);
    try {
      const r = await api<{ codes: string[] }>('/auth/two-factor/confirm', 'POST', { code: new FormData(e.currentTarget).get('code') });
      setCodes(r.codes);
      setSetup(null);
      await q.refetch();
      toast('İki adımlı giriş açıldı');
    } catch (err) { toast((err as Error).message, true); }
    setBusy(false);
  };
  // Kodlar gösterildikten sonra "Tamam" denince oturum bilgisi tazelenir; zorunlu kurulum ekranı o zaman kapanır
  const done = () => { setCodes(null); void client.invalidateQueries({ queryKey: ['/auth/me'] }); };
  if (codes) return <Card title="İki adımlı giriş açıldı"><CodeList codes={codes} /><p><button className="btn primary" onClick={done}>Kodları sakladım, tamam</button></p></Card>;
  return (
    <Loaded q={q}>{(s) => s.on ? (
      <Card title="İki adımlı giriş">
        <Facts items={[['Durum', <span className="badge green">Açık</span>], ['Kalan yedek kod', num(s.codesLeft)], ...(s.required ? [['Firma kuralı', 'Herkes için zorunlu'] as [string, string]] : [])]} />
        <p className="muted">Girişte şifrenizden sonra telefonunuzdaki doğrulama uygulamasının gösterdiği altı haneli kod sorulur.</p>
        {ask === 'kod' ? <AskPassword label="Yedek kodları yenile" onCancel={() => setAsk(null)} onDone={async (password) => { const r = await api<{ codes: string[] }>('/auth/two-factor/codes', 'POST', { password }); setAsk(null); setCodes(r.codes); }} />
          : ask === 'kapat' ? <AskPassword label="İki adımlı girişi kapat" onCancel={() => setAsk(null)} onDone={async (password) => { await api('/auth/two-factor/off', 'POST', { password }); setAsk(null); toast('İki adımlı giriş kapatıldı'); await q.refetch(); void client.invalidateQueries({ queryKey: ['/auth/me'] }); }} />
          : <div className="tf-row"><button className="btn" onClick={() => setAsk('kod')}>Yedek kodları yenile</button>{!s.required && <button className="btn danger" onClick={() => setAsk('kapat')}>Kapat</button>}</div>}
      </Card>
    ) : setup ? (
      <Card title="Telefonunuzu eşleştirin">
        <ol className="tf-steps">
          <li>Telefonunuza bir doğrulama uygulaması kurun (Google Authenticator, Microsoft Authenticator ya da benzeri).</li>
          <li>Uygulamada "hesap ekle" deyip bu kare kodu okutun.<div className="tf-qr"><img src={qr} alt="Doğrulama uygulamasıyla okutulacak kare kod" width={205} height={205} /></div>
            <small>Kodu okutamıyorsanız uygulamaya şu anahtarı elle yazın: <code>{setup.secret.replace(/(.{4})/g, '$1 ').trim()}</code></small></li>
          <li>Uygulamanın gösterdiği altı haneli kodu yazın.
            <form className="tf-ask" onSubmit={confirm}>
              <div className="field"><label htmlFor="tfc">Doğrulama kodu</label><input id="tfc" name="code" inputMode="numeric" autoComplete="one-time-code" pattern="[0-9 ]{6,7}" maxLength={7} required autoFocus /></div>
              <div className="tf-row"><button className="btn primary" disabled={busy}>Doğrula ve aç</button><button type="button" className="btn quiet" onClick={() => setSetup(null)}>Vazgeç</button></div>
            </form></li>
        </ol>
      </Card>
    ) : (
      <Card title="İki adımlı giriş">
        {forced ? <p><b>Firmanız iki adımlı girişi zorunlu tutuyor.</b> Devam etmek için hesabınızda açmanız gerekiyor; kurulum bir iki dakika sürer.</p>
          : <p>Şifreniz ele geçse bile hesabınıza girilemez: girişte şifreden sonra telefonunuzdaki uygulamanın ürettiği kod da sorulur. Kod yalnızca sizin telefonunuzda üretilir; mesaj ya da e-posta beklemezsiniz.</p>}
        <p><button className="btn primary" disabled={busy} onClick={start}>Kurulumu başlat</button></p>
      </Card>
    )}</Loaded>
  );
}

export const TwoFactorPage = () => <Page title="İki adımlı giriş" back="/hesap" narrow><TwoFactorBody /></Page>;

interface Policy { required: boolean; users: number; withTwoFactor: number }
interface Summary { tables: number; files: number; bytes: number }

/** Ayarlar > Güvenlik ve veriler: iki adımlı giriş zorunluluğu, denetim kaydı, bütün veriyi indirme. */
export function SecuritySettings() {
  const [sub] = useSub();
  const policy = useGet<Policy>('/auth/two-factor/policy');
  const summary = useGet<Summary>('/export/summary');
  const send = useSend('Kaydedildi');
  if (sub === 'denetim') return <AuditLog />;
  const p = policy.data;
  return (
    <Page title="Güvenlik ve veriler" back="/ayarlar" narrow>
      <Card title="İki adımlı giriş">
        <p>Girişte şifreden sonra telefondaki doğrulama uygulamasının ürettiği kod da sorulur. Her kullanıcı kendi hesabında açar (sağ üstte hesap menüsü, İki adımlı giriş).</p>
        {p && <Facts items={[['Açmış olan', `${num(p.withTwoFactor)} / ${num(p.users)} kullanıcı`], ['Firma kuralı', p.required ? 'Herkes için zorunlu' : 'İsteyen açar']]} />}
        {p && (p.required
          ? <ConfirmButton label="Zorunluluğu kaldır" question="İki adımlı giriş zorunluluğu kaldırılsın mı? Açmış olanların ayarı değişmez." confirm="Kaldır" onConfirm={() => send.mutate({ path: '/auth/two-factor/policy', method: 'PUT', body: { required: false } })} />
          : <ConfirmButton label="Herkes için zorunlu tut" className="btn primary" question="Zorunlu tutulunca henüz açmamış kullanıcılar bir sonraki girişlerinde önce iki adımlı girişi kurar, kurmadan başka ekran açamaz. Devam edilsin mi?" confirm="Zorunlu tut" onConfirm={() => send.mutate({ path: '/auth/two-factor/policy', method: 'PUT', body: { required: true } })} />)}
        <p className="muted">Telefonunu kaybeden kullanıcı yedek kodlarından biriyle girer. Yedek kodu da yoksa Ayarlar, Kullanıcılar'da kullanıcıyı açıp "İki adımlı girişi sıfırla" deyin.</p>
      </Card>
      <Card title="Denetim kaydı">
        <p>Kim ne zaman girdi, hatalı giriş denemeleri, kullanıcı, rol ve ayar değişiklikleri, kayıtlarda yapılan işlemler. Kayıtlar silinemez ve değiştirilemez; Excel'e aktarılır.</p>
        <p><Link className="btn" to="/ayarlar/guvenlik?s=denetim">Denetim kaydını aç</Link></p>
      </Card>
      <Card title="Verilerimi indir">
        <p>Firmanızın Derlip'teki bütün kayıtları ve eklediğiniz dosyalar tek bir arşiv dosyası olarak iner. Her kayıt türü Excel'de açılan ayrı bir çizelgedir. Kendi yedeğinizi almak ya da verinizi başka bir programa taşımak için kullanılır.</p>
        {summary.data && <Facts items={[['Kayıt türü', num(summary.data.tables)], ['Eklenmiş dosya', `${num(summary.data.files)} dosya, ${num(Math.round(summary.data.bytes / 1024 / 1024))} MB`]]} />}
        <p><a className="btn primary" href="/api/export/all" download data-view>Bütün veriyi indir</a></p>
        <p className="muted">Şifreler ve bağlantı anahtarları arşive konmaz. İndirme denetim kaydına yazılır. Arşiv firmanızın bütün müşteri ve çalışan bilgilerini içerir; güvenli bir yerde saklayın.</p>
      </Card>
    </Page>
  );
}

interface Event { id: number; at: string; user: string; kind: string; detail: string | null; ip: string | null }
interface Change { at: string; user: string; record: string; message: string }

function AuditLog() {
  const [tab, setTab] = useState<'olay' | 'kayit'>('olay');
  const [text, setText] = useState('');
  const [kind, setKind] = useState('');
  const [from, setFrom] = useState('');
  const [to, setTo] = useState('');
  const q = useDebounced(text);
  const events = usePage<Event, { kinds?: Record<string, number> }>('/audit/page', { q, kind, from, to }, { enabled: tab === 'olay' });
  const changes = usePage<Change>('/audit/changes', { q, from, to }, { enabled: tab === 'kayit' });
  const kinds = Object.entries(events.facets?.kinds ?? {});
  return (
    <Page title="Denetim kaydı" back="/ayarlar/guvenlik" sub="Kayıtlar silinemez ve değiştirilemez">
      <div className="pad"><Tabs value={tab} onChange={setTab} options={[['olay', 'Girişler ve yönetim'], ['kayit', 'Kayıt değişiklikleri']]} /></div>
      <div className="pad audit-filter"><Search value={text} onChange={setText} placeholder="Kullanıcı ya da işlem ara" /><DateRange from={from} to={to} onFrom={setFrom} onTo={setTo} /></div>
      {tab === 'olay' && kinds.length > 0 && <div className="pad"><Chips value={kind} onChange={setKind} options={[['', 'Tümü'], ...kinds.map(([k, n]) => [k, k, n] as [string, string, number])]} /></div>}
      {tab === 'olay' ? (
        <Table rows={events.rows} rowKey={(r) => r.id} csv="denetim-kaydi" empty="Bu süzgece uyan kayıt yok."
          paged={{ total: events.total, more: events.more, busy: events.busy, sort: null, onSort: () => {}, all: events.all }}
          phone={(r) => ({ title: `${r.kind}${r.detail ? `: ${r.detail}` : ''}`, sub: `${r.user} · ${stamp(r.at)}`, right: r.ip ?? '' })}
          columns={[{ head: 'Zaman', cell: (r) => stamp(r.at), text: (r) => stamp(r.at), width: '150px' },
            { head: 'Kullanıcı', cell: (r) => r.user, text: (r) => r.user },
            { head: 'Olay', cell: (r) => <span className={`badge ${r.kind === 'Hatalı giriş' ? 'red' : r.kind === 'Giriş' ? 'green' : ''}`}>{r.kind}</span>, text: (r) => r.kind },
            { head: 'Ayrıntı', cell: (r) => r.detail ?? '', text: (r) => r.detail ?? '' },
            { head: 'Bağlantı adresi', cell: (r) => r.ip ?? '', text: (r) => r.ip ?? '' }]} />
      ) : (
        <Table rows={changes.rows} rowKey={(r) => `${r.at}-${r.record}-${r.message}`} csv="kayit-degisiklikleri" empty="Bu süzgece uyan kayıt yok."
          paged={{ total: changes.total, more: changes.more, busy: changes.busy, sort: null, onSort: () => {}, all: changes.all }}
          phone={(r) => ({ title: r.message, sub: `${r.user} · ${r.record} · ${stamp(r.at)}` })}
          columns={[{ head: 'Zaman', cell: (r) => stamp(r.at), text: (r) => stamp(r.at), width: '150px' },
            { head: 'Kullanıcı', cell: (r) => r.user, text: (r) => r.user },
            { head: 'Kayıt', cell: (r) => r.record, text: (r) => r.record },
            { head: 'Yapılan', cell: (r) => r.message, text: (r) => r.message }]} />
      )}
    </Page>
  );
}
