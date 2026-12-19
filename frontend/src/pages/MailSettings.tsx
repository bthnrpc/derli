import { useState } from 'react';
import { useQueryClient } from '@tanstack/react-query';
import { useGet, useSend } from '../api';
import { Card, FormPage, Loaded, Page } from '../ui';

export interface MailInfo { ready: boolean; host: string; port: number; security: string; username: string | null; hasPassword: boolean; fromAddress: string; fromName: string | null }

/** Giden e-posta sunucusu. Fatura, teklif ve satış belgeleri müşteriye bu hesaptan gider. */
export function MailSettings() {
  const client = useQueryClient();
  const q = useGet<MailInfo>('/mail/settings');
  const send = useSend('E-posta ayarı kaydedildi');
  const test = useSend('Deneme iletisi gönderildi');
  const [edit, setEdit] = useState(false);
  const [to, setTo] = useState('');
  const m = q.data;
  if (!m) return <Page title="E-posta" back="/ayarlar" narrow><Loaded q={q}>{() => null}</Loaded></Page>;
  if (edit || !m.ready) return <FormPage title="E-posta sunucusu" sub="Bilgileri e-posta sağlayıcınız verir. Gmail ve Outlook'ta normal şifre değil, uygulama şifresi gerekir." busy={send.isPending} onClose={() => (m.ready ? setEdit(false) : history.back())}
    initial={{ ...m, password: '' }}
    fields={[{ name: 'host', label: 'Giden sunucu (SMTP)', required: true, hint: 'Örnek: smtp.gmail.com, smtp.office365.com' }, { name: 'port', label: 'Kapı', type: 'int', required: true, half: true, hint: 'Çoğunlukla 587' },
      { name: 'security', label: 'Güvenlik', type: 'select', half: true, options: [{ value: 'STARTTLS', label: 'STARTTLS (587)' }, { value: 'SSL', label: 'SSL (465)' }, { value: 'NONE', label: 'Şifresiz (önerilmez)' }] },
      { name: 'username', label: 'Kullanıcı adı', half: true, hint: 'Çoğunlukla e-posta adresinizdir.' }, { name: 'password', label: 'Şifre', type: 'password', half: true, hint: m.hasPassword ? 'Değiştirmeyecekseniz boş bırakın. Şifreli saklanır.' : 'Şifreli saklanır, ekranda bir daha gösterilmez.' },
      { name: 'fromAddress', label: 'Gönderen adres', type: 'email', required: true, half: true }, { name: 'fromName', label: 'Gönderen adı', half: true, hint: 'Müşterinin gördüğü ad, örnek: firma adınız' }]}
    onSubmit={(v) => send.mutate({ path: '/mail/settings', method: 'PUT', body: v }, { onSuccess: () => { client.invalidateQueries(); setEdit(false); } })} />;
  return (
    <Page title="E-posta" sub="Fatura, teklif ve satış belgeleri müşteriye buradaki hesaptan PDF ekiyle gider." back="/ayarlar" narrow action={<button className="btn small" onClick={() => setEdit(true)}>Düzenle</button>}>
      <Card title={m.fromName ? `${m.fromName} <${m.fromAddress}>` : m.fromAddress} sub={`${m.host}, kapı ${m.port}, ${m.security}${m.username ? `, ${m.username}` : ''}`}>
        <div className="form">
          <div className="field cell"><label htmlFor="deneme">Deneme iletisi gönder</label><input id="deneme" type="email" value={to} onChange={(e) => setTo(e.target.value)} placeholder="Kendi adresiniz" /><small>Ayar doğruysa birkaç saniye içinde gelir.</small></div>
          <div className="cell actions"><button className="btn primary" disabled={!to.trim() || test.isPending} onClick={() => test.mutate({ path: '/mail/test', body: { to } })}>{test.isPending ? 'Gönderiliyor…' : 'Dene'}</button></div>
        </div>
      </Card>
    </Page>
  );
}
