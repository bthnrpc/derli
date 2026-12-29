import { useState } from 'react';
import { Link, useNavigate } from 'react-router-dom';
import { getTheme, setTheme, type Theme } from '../theme';
import { useQueryClient } from '@tanstack/react-query';
import { api, type Me, type Org, pickBranches, usePickedBranches, useGet, useSend } from '../api';
import type { Inbox } from './Notifications';
import { toast } from '../toast';
import { Card, FormPage, Page, useSub } from '../ui';
import { TwoFactorPage } from './Security';

/** Hesap satırları; hem sayfada hem sağdan açılan panelde kullanılır. onInbox verilirse bildirimler panelde açılır. */
export function AccountRows({ me, onInbox, inboxLink }: { me: Me; onInbox?: () => void; inboxLink?: boolean }) {
  const client = useQueryClient();
  const go = useNavigate();
  const [theme, setShown] = useState(getTheme);
  const inbox = useGet<Inbox>('/notifications');
  const logout = async () => {
    try {
      await api('/auth/logout', 'POST', {});
      // Çıkan kullanıcı tanıtım sayfasına değil giriş ekranına düşer
      go('/giris', { replace: true });
      await client.resetQueries();
    } catch (e) {
      toast((e as Error).message, true);
    }
  };
  const org = useGet<Org>('/org').data;
  const allowed = org?.allowed ?? [];
  const picked = usePickedBranches().filter((id) => allowed.includes(id));
  // Seçim değişince bütün listeler yeni şubeyle yeniden okunur
  const pick = (ids: number[]) => { pickBranches(ids.length === allowed.length ? [] : ids); client.invalidateQueries(); };
  const news = inbox.data?.unseen ? `${inbox.data.unseen} yeni` : '';
  return (
    <div className="acct">
      <div className="acct-who"><span className="avatar">{me.fullName.split(' ').map((w) => w[0]).slice(0, 2).join('')}</span><div><b>{me.fullName}</b><small>{me.username} · {me.roleName}</small></div></div>
      {allowed.length > 1 && org && (
        <div className="acct-branches" role="group" aria-label="Şube">
          <label><input type="checkbox" checked={!picked.length} onChange={() => pick([])} /><b>Bütün şubeler</b></label>
          {org.companies.filter((c) => c.branches.some((b) => allowed.includes(b.id))).map((c) => (
            <div key={c.id}>{org.companies.length > 1 && <small>{c.name}</small>}
              {c.branches.filter((b) => allowed.includes(b.id)).map((b) => <label key={b.id}><input type="checkbox" checked={picked.includes(b.id)} onChange={() => pick(picked.includes(b.id) ? picked.filter((x) => x !== b.id) : [...picked, b.id])} />{b.name}</label>)}
            </div>
          ))}
          {picked.length > 1 && <p>Yeni kayıt ilk seçili şubeye yazılır: {org.companies.flatMap((c) => c.branches).find((b) => b.id === picked[0])?.name}</p>}
        </div>
      )}
      {onInbox && <button type="button" onClick={onInbox}>Bildirimler{news && <i>{news}</i>}</button>}
      {!onInbox && inboxLink && <Link to="/bildirimler">Bildirimler{news && <i>{news}</i>}</Link>}
      {me.modules.includes('personel') && <Link to="/mesaim">Mesaim ve izinlerim</Link>}
      <Link to="/hesap?s=sifre">Şifre değiştir</Link>
      <Link to="/hesap?s=ikiadim">İki adımlı giriş: {me.twoFactor === 'ON' ? 'açık' : 'kapalı'}</Link>
      <Link to="/hesap?s=eposta">{me.email ? `E-posta: ${me.email}` : 'E-posta adresi ekle'}</Link>
      <Link to="/baglan">Yapay zekâ bağlantılarım</Link>
      <Link to={`/yardim?s=yeni&sayfa=${encodeURIComponent(window.location.pathname)}`}>Derlip'e yaz: hata bildir, yardım iste</Link>
      {me.role === 'ADMIN' && <Link to="/ayarlar">Ayarlar</Link>}
      <div className="acct-theme" role="group" aria-label="Görünüm"><span>Görünüm</span>
        {([['light', 'Açık'], ['dark', 'Koyu'], ['system', 'Cihaz']] as [Theme, string][]).map(([v, l]) => <button key={v} type="button" aria-pressed={theme === v} onClick={() => { setTheme(v); setShown(v); }}>{l}</button>)}
      </div>
      <button type="button" className="acct-out" onClick={logout}>Çıkış yap</button>
    </div>
  );
}

export function Account({ me }: { me: Me }) {
  const [sub, open] = useSub();
  const send = useSend('Şifre değiştirildi');
  const mail = useSend('E-posta kaydedildi');
  if (sub === 'sifre')
    return <FormPage title="Şifre değiştir" busy={send.isPending} onClose={() => open(null)}
      fields={[{ name: 'current', label: 'Mevcut şifre', type: 'password', required: true }, { name: 'next', label: 'Yeni şifre', type: 'password', required: true, hint: 'En az 8 karakter.' }]}
      onSubmit={(v) => send.mutate({ path: '/auth/password', body: v }, { onSuccess: () => open(null) })} />;
  if (sub === 'ikiadim') return <TwoFactorPage />;
  if (sub === 'eposta')
    return <FormPage title="E-posta adresim" busy={mail.isPending} onClose={() => open(null)} initial={{ email: me.email }}
      fields={[{ name: 'email', label: 'E-posta', type: 'email', hint: 'Şifrenizi unutursanız yenileme bağlantısı bu adrese gönderilir.' }]}
      onSubmit={(v) => mail.mutate({ path: '/auth/email', method: 'PUT', body: v }, { onSuccess: () => open(null) })} />;
  return (
    <Page title="Hesabım" narrow>
      <Card><AccountRows me={me} inboxLink /></Card>
    </Page>
  );
}
