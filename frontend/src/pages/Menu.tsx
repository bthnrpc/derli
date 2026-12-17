import { useQueryClient } from '@tanstack/react-query';
import { api, type Me, useSend } from '../api';
import { T } from '../format';
import { toast } from '../toast';
import { Card, FormPage, Page, Row, useSub } from '../ui';

export function Account({ me }: { me: Me }) {
  const client = useQueryClient();
  const [sub, open] = useSub();
  const send = useSend('Şifre değiştirildi');
  const logout = async () => {
    try {
      await api('/auth/logout', 'POST', {});
      await client.resetQueries();
    } catch (e) {
      toast((e as Error).message, true);
    }
  };
  if (sub === 'sifre')
    return <FormPage title="Şifre değiştir" busy={send.isPending} onClose={() => open(null)}
      fields={[{ name: 'current', label: 'Mevcut şifre', type: 'password', required: true }, { name: 'next', label: 'Yeni şifre', type: 'password', required: true, hint: 'En az 8 karakter.' }]}
      onSubmit={(v) => send.mutate({ path: '/auth/password', body: v }, { onSuccess: () => open(null) })} />;
  return (
    <Page title="Hesabım" narrow>
      <Card>
        <Row title={me.fullName} sub={`${me.username}, ${T[me.role]}`} />
        <Row onClick={() => open('sifre')} title="Şifre değiştir" right="›" />
        {me.role !== 'TECHNICIAN' && <Row to="/ayarlar" title="Ayarlar" right="›" />}
        <Row onClick={logout} title="Çıkış yap" right="›" />
      </Card>
    </Page>
  );
}
