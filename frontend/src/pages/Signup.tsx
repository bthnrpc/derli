import { type FormEvent, useState } from 'react';
import { api } from '../api';
import { Dropdown } from '../select';
import { useLegal } from './Landing';

export interface SignupInfo { open: boolean; domain: string; needsCode: boolean; packs: { key: string; name: string; desc: string }[]; /** Kayıt e-postadaki bağlantıyla tamamlanır. */ verify: boolean; trialDays: number }

const slugOf = (s: string) => s.toLocaleLowerCase('tr').replace(/ç/g, 'c').replace(/ğ/g, 'g').replace(/ı/g, 'i').replace(/ö/g, 'o').replace(/ş/g, 's').replace(/ü/g, 'u').replace(/[^a-z0-9]+/g, '-').replace(/^-+|-+$/g, '').slice(0, 40);

/** Yeni firma kaydı: firmanın kendi veritabanı açılır ve kendi adresi olur. Yalnızca çok firmalı (online) kurulumda, ana adreste görünür. */
export function Signup({ info, onBack }: { info: SignupInfo; onBack: () => void }) {
  const [v, setV] = useState({ company: '', slug: '', fullName: '', username: '', password: '', code: '', pack: '', email: '', phone: '' });
  const [pending, setPending] = useState(false);
  const legal = useLegal();
  const [agreed, setAgreed] = useState(false);
  const mustAgree = !!(legal?.terms || legal?.privacy);
  const [touched, setTouched] = useState(false);
  const [error, setError] = useState('');
  const [busy, setBusy] = useState(false);
  const [done, setDone] = useState<string | null>(null);
  const set = (k: keyof typeof v) => (e: { target: { value: string } }) => setV((old) => ({ ...old, [k]: e.target.value, ...(k === 'company' && !touched ? { slug: slugOf(e.target.value) } : {}) }));
  const address = (host: string) => `${location.protocol}//${host}${location.port ? `:${location.port}` : ''}`;
  const submit = async (e: FormEvent) => {
    e.preventDefault();
    setBusy(true);
    setError('');
    try {
      const r = await api<{ host: string; pending: boolean }>('/signup', 'POST', v);
      if (r.pending) setPending(true);
      else setDone(address(r.host));
    } catch (err) {
      setError((err as Error).message);
    }
    setBusy(false);
  };
  if (pending) return (
    <main className="login"><div className="login-box">
      <p className="brand">derlip</p>
      <h1>E-postanızı kontrol edin</h1>
      <p className="muted">{v.email} adresine bir bağlantı gönderdik. Bağlantıya tıklayınca firmanız kurulur ve {info.trialDays} günlük denemeniz başlar. Bağlantı 48 saat geçerlidir; ileti gelmediyse gereksiz klasörüne bakın.</p>
      <button type="button" className="btn quiet" onClick={onBack}>Giriş ekranına dön</button>
    </div></main>
  );
  if (done) return (
    <main className="login"><div className="login-box">
      <p className="brand">derlip</p>
      <h1>Firmanız hazır</h1>
      <p className="muted">Bundan sonra programa aşağıdaki adresten gireceksiniz. Adresi kaydedin; kullanıcı adınız ve şifreniz az önce yazdıklarınızdır.</p>
      <a className="btn primary" href={done}>{done.replace(/^https?:\/\//, '')}</a>
    </div></main>
  );
  return (
    <main className="login">
      <form onSubmit={submit} className="signup">
        <a className="brand" href="/">derlip</a>
        <p className="muted">{info.trialDays} gün ücretsiz deneyin. Kart bilgisi istenmez, kurulum yok; bir dakikada hazır.</p>
        <h2>Firmanız</h2>
        <div className="field"><label htmlFor="k-firma">Firma adı</label><input id="k-firma" value={v.company} onChange={set('company')} maxLength={200} required /></div>
        <div className="field"><label htmlFor="k-adres">Adresiniz</label><input id="k-adres" value={v.slug} onChange={(e) => { setTouched(true); setV({ ...v, slug: slugOf(e.target.value) || e.target.value.toLowerCase() }); }} pattern="[a-z][a-z0-9-]{2,39}" autoCapitalize="none" required />
          <small>{v.slug || 'firmaniz'}.{info.domain} adresinden gireceksiniz. Küçük harf, rakam ve tire.</small></div>
        {info.packs.length > 0 && <div className="field full"><label htmlFor="k-paket">Ne iş yapıyorsunuz?</label>
          <Dropdown id="k-paket" label="Ne iş yapıyorsunuz?" value={v.pack} onChange={(x) => setV({ ...v, pack: String(x) })} options={[{ id: '', label: 'Seçmeyeceğim, hepsi açık olsun' }, ...info.packs.map((p) => ({ id: p.key, label: p.name, hint: p.desc }))]} />
          <small>Program işinize uygun uygulamalarla açılır. Sonradan Mağaza'dan uygulama ekleyip çıkarabilirsiniz.</small></div>}
        <h2>Hesabınız</h2>
        <div className="field"><label htmlFor="k-ad">Adınız soyadınız</label><input id="k-ad" value={v.fullName} onChange={set('fullName')} maxLength={120} required /></div>
        <div className="field"><label htmlFor="k-eposta">E-posta</label><input id="k-eposta" type="email" value={v.email} onChange={set('email')} maxLength={160} autoComplete="email" required={info.verify} /><small>{info.verify ? 'Kaydı tamamlamak için bu adrese bir bağlantı göndereceğiz.' : 'Şifrenizi unutursanız bu adrese bağlantı gönderilir.'}</small></div>
        <div className="field"><label htmlFor="k-kullanici">Kullanıcı adı</label><input id="k-kullanici" value={v.username} onChange={(e) => setV({ ...v, username: e.target.value.toLowerCase() })} pattern="[a-z0-9._-]{3,60}" autoCapitalize="none" autoComplete="username" required /></div>
        <div className="field"><label htmlFor="k-sifre">Şifre</label><input id="k-sifre" type="password" value={v.password} onChange={set('password')} minLength={8} maxLength={72} autoComplete="new-password" required /><small>En az 8 karakter.</small></div>
        <div className="field"><label htmlFor="k-tel">Telefon</label><input id="k-tel" type="tel" value={v.phone} onChange={set('phone')} maxLength={40} autoComplete="tel" /><small>İsteğe bağlı; kurulumda yardım için arayabiliriz.</small></div>
        {info.needsCode && <div className="field"><label htmlFor="k-kod">Kayıt kodu</label><input id="k-kod" value={v.code} onChange={set('code')} required /><small>Size verilen kod.</small></div>}
        {mustAgree && <label className="check"><input type="checkbox" checked={agreed} onChange={(e) => setAgreed(e.target.checked)} required /><span>{legal?.terms && <><a className="link-plain" href="/kosullar" target="_blank" rel="noreferrer">Kullanım koşullarını</a>{legal?.privacy ? ' ve ' : ' '}</>}{legal?.privacy && <><a className="link-plain" href="/kvkk" target="_blank" rel="noreferrer">kişisel verilerin korunması metnini</a> </>}okudum, kabul ediyorum.</span></label>}
        {error && <p className="form-error" role="alert">{error}</p>}
        <button className="btn primary" disabled={busy || (mustAgree && !agreed)}>{busy ? 'Firmanız kuruluyor…' : 'Firmayı kur'}</button>
        <button type="button" className="btn quiet" onClick={onBack}>Giriş ekranına dön</button>
      </form>
    </main>
  );
}
