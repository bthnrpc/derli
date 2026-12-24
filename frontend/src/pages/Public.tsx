import { type FormEvent, type ReactElement, useEffect, useRef, useState } from 'react';
import { api } from '../api';

/** Oturum istemeyen iki sayfa: kayıt e-postasındaki bağlantı ve şifre yenileme bağlantısı. */
export function publicAuthPage(): ReactElement | null {
  const path = window.location.pathname;
  if (path.startsWith('/kayit-onay/')) return <ConfirmSignup token={path.slice('/kayit-onay/'.length)} />;
  if (path.startsWith('/sifre-sifirla/')) return <ResetPassword token={path.slice('/sifre-sifirla/'.length)} />;
  return null;
}

/** Kayıt e-postasındaki bağlantı: firmayı kurar ve adresini gösterir. */
function ConfirmSignup({ token }: { token: string }) {
  const [host, setHost] = useState<string | null>(null);
  const [error, setError] = useState('');
  const asked = useRef(false);
  useEffect(() => {
    // Geliştirme kipinde etki iki kez çalışır; firma bir kez kurulsun
    if (asked.current) return;
    asked.current = true;
    api<{ host: string }>(`/signup/confirm/${token}`, 'POST', {}).then((r) => setHost(r.host)).catch((e) => setError((e as Error).message));
  }, [token]);
  const address = host ? `${location.protocol}//${host}${location.port ? `:${location.port}` : ''}` : '';
  return (
    <main className="login"><div className="login-box">
      <p className="brand">derlip</p>
      {!host && !error && <><h1>Firmanız kuruluyor</h1><p className="muted">Bu birkaç saniye sürer, sayfayı kapatmayın.</p></>}
      {error && <><h1>Kayıt tamamlanamadı</h1><p className="form-error" role="alert">{error}</p><a className="btn" href="/">Ana sayfaya dön</a></>}
      {host && <><h1>Firmanız hazır</h1>
        <p className="muted">Bundan sonra programa aşağıdaki adresten gireceksiniz. Adresi kaydedin; kullanıcı adınız ve şifreniz kayıtta yazdıklarınızdır.</p>
        <a className="btn primary" href={address}>{host}</a></>}
    </div></main>
  );
}

/** Şifre yenileme bağlantısı: yeni şifre iki kez yazılır. */
function ResetPassword({ token }: { token: string }) {
  const [a, setA] = useState('');
  const [b, setB] = useState('');
  const [error, setError] = useState('');
  const [busy, setBusy] = useState(false);
  const [done, setDone] = useState(false);
  const submit = async (e: FormEvent) => {
    e.preventDefault();
    if (a !== b) return setError('İki şifre aynı değil');
    setBusy(true);
    setError('');
    try {
      await api('/auth/reset', 'POST', { token, password: a });
      setDone(true);
    } catch (err) {
      setError((err as Error).message);
    }
    setBusy(false);
  };
  if (done) return (
    <main className="login"><div className="login-box">
      <p className="brand">derlip</p><h1>Şifreniz değişti</h1><p className="muted">Yeni şifrenizle giriş yapabilirsiniz.</p><a className="btn primary" href="/">Giriş yap</a>
    </div></main>
  );
  return (
    <main className="login">
      <form onSubmit={submit}>
        <p className="brand">derlip</p>
        <p className="muted">Yeni şifrenizi yazın</p>
        <div className="field"><label htmlFor="s1">Yeni şifre</label><input id="s1" type="password" value={a} onChange={(e) => setA(e.target.value)} minLength={8} maxLength={72} autoComplete="new-password" required /><small>En az 8 karakter.</small></div>
        <div className="field"><label htmlFor="s2">Yeni şifre, bir kez daha</label><input id="s2" type="password" value={b} onChange={(e) => setB(e.target.value)} minLength={8} maxLength={72} autoComplete="new-password" required /></div>
        {error && <p className="form-error" role="alert">{error}</p>}
        <button className="btn primary" disabled={busy}>{busy ? 'Kaydediliyor…' : 'Şifreyi değiştir'}</button>
        <a className="btn quiet" href="/">Giriş ekranına dön</a>
      </form>
    </main>
  );
}

/** Giriş ekranındaki "Şifremi unuttum": kullanıcı adı ya da e-posta yazılır; hesap olsun olmasın aynı cevap gösterilir. */
export function Forgot({ onBack }: { onBack: () => void }) {
  const [user, setUser] = useState('');
  const [busy, setBusy] = useState(false);
  const [sent, setSent] = useState(false);
  const [error, setError] = useState('');
  const submit = async (e: FormEvent) => {
    e.preventDefault();
    setBusy(true);
    setError('');
    try {
      await api('/auth/forgot', 'POST', { user });
      setSent(true);
    } catch (err) {
      setError((err as Error).message);
    }
    setBusy(false);
  };
  if (sent) return (
    <main className="login"><div className="login-box">
      <p className="brand">derlip</p><h1>E-postanızı kontrol edin</h1>
      <p className="muted">Bu hesap kayıtlıysa ve e-posta adresi tanımlıysa, şifre yenileme bağlantısı o adrese gönderildi. Bağlantı bir saat geçerlidir. İleti gelmezse yöneticinizden şifrenizi değiştirmesini isteyin.</p>
      <button type="button" className="btn" onClick={onBack}>Giriş ekranına dön</button>
    </div></main>
  );
  return (
    <main className="login">
      <form onSubmit={submit}>
        <p className="brand">derlip</p>
        <p className="muted">Şifrenizi yenilemek için kullanıcı adınızı ya da e-posta adresinizi yazın</p>
        <div className="field"><label htmlFor="un">Kullanıcı adı ya da e-posta</label><input id="un" value={user} onChange={(e) => setUser(e.target.value)} maxLength={160} autoCapitalize="none" autoComplete="username" required /></div>
        {error && <p className="form-error" role="alert">{error}</p>}
        <button className="btn primary" disabled={busy}>{busy ? 'Gönderiliyor…' : 'Bağlantı gönder'}</button>
        <button type="button" className="btn quiet" onClick={onBack}>Giriş ekranına dön</button>
      </form>
    </main>
  );
}
