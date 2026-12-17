import { Link, useParams } from 'react-router-dom';
import { type Definition, type DefinitionKind, type Me, type Settings, useDefs, useGet, type User, useSend } from '../api';
import { money, num, T } from '../format';
import { Card, ConfirmButton, type FieldSpec, FormPage, Loaded, Page, Row, useSub } from '../ui';

const SECTIONS: { key: string; name: string; desc: string; needs?: string; admin?: boolean; lists: DefinitionKind[]; fields: (keyof Settings)[] }[] = [
  { key: 'genel', name: 'Genel', desc: 'Firma adı', lists: [], fields: ['companyName'] },
  { key: 'musteri', name: 'Müşteriler', desc: 'Varsayılan vade, müşteri grupları', lists: ['CUSTOMER_GROUP'], fields: ['paymentDays'] },
  { key: 'servis', name: 'Servis', desc: 'Saat ücreti, bakım uyarısı, servis türleri', needs: 'servis', lists: ['TICKET_TYPE'], fields: ['hourlyRate', 'laborVatRate', 'maintenanceNoticeDays'] },
  { key: 'stok', name: 'Stok', desc: 'Uyarı sınırı, ürün türleri, birimler', needs: 'stok', lists: ['PRODUCT_TYPE', 'UNIT'], fields: ['lowStockDefault'] },
  { key: 'satis', name: 'Satış', desc: 'Çek uyarısı, ödeme yöntemleri', needs: 'satis', lists: ['PAYMENT_METHOD'], fields: ['chequeNoticeDays'] },
  { key: 'proje', name: 'Projeler', desc: 'Yeni planların başlangıç değerleri', needs: 'proje', lists: [], fields: [] },
  { key: 'kullanici', name: 'Kullanıcılar', desc: 'Kim girebilir, neyi görür', admin: true, lists: [], fields: [] },
];
const LIST: Record<DefinitionKind, [string, string]> = {
  PRODUCT_TYPE: ['Ürün türleri', 'Örn. Toner, Drum, Yazıcı'], UNIT: ['Birimler', 'Örn. Adet, Kutu, Litre'], TICKET_TYPE: ['Servis türleri', 'Örn. Arıza, Keşif, Eğitim'],
  PAYMENT_METHOD: ['Ödeme yöntemleri', 'Örn. Nakit, Kapıda ödeme'], CUSTOMER_GROUP: ['Müşteri grupları', 'Örn. Kamu, Okul, Bayi'],
};
const FIELD: Record<keyof Settings, FieldSpec & { show?: never; read: (s: Settings) => string }> = {
  companyName: { name: 'companyName', label: 'Firma adı', read: (s) => s.companyName || 'Girilmedi' },
  paymentDays: { name: 'paymentDays', label: 'Yeni müşterinin vadesi (gün)', type: 'int', required: true, read: (s) => `${s.paymentDays} gün` },
  hourlyRate: { name: 'hourlyRate', label: 'Servis saat ücreti (₺, KDV hariç)', type: 'number', required: true, hint: 'Yeni servis kayıtlarına yazılır, kayıt içinden değiştirilebilir.', read: (s) => money(s.hourlyRate) },
  laborVatRate: { name: 'laborVatRate', label: 'İşçilik KDV %', type: 'int', required: true, read: (s) => `%${s.laborVatRate}` },
  maintenanceNoticeDays: { name: 'maintenanceNoticeDays', label: 'Bakım kaç gün önceden hatırlatılsın?', type: 'int', required: true, read: (s) => `${s.maintenanceNoticeDays} gün` },
  lowStockDefault: { name: 'lowStockDefault', label: 'Stok kaç kalınca uyarılsın?', type: 'number', required: true, hint: 'Kendi sınırı girilmemiş bütün ürünlerde geçerlidir. 0 yazarsanız uyarılmaz.', read: (s) => num(s.lowStockDefault) },
  chequeNoticeDays: { name: 'chequeNoticeDays', label: 'Çek vadesi kaç gün önceden hatırlatılsın?', type: 'int', required: true, read: (s) => `${s.chequeNoticeDays} gün` },
};

export function SettingsPage({ me }: { me: Me }) {
  const { section } = useParams();
  const admin = me.role === 'ADMIN';
  const visible = SECTIONS.filter((s) => (!s.needs || me.modules.includes(s.needs)) && (!s.admin || admin));
  const s = visible.find((x) => x.key === section);
  if (!s) return <Page title="Ayarlar" narrow><Card>{visible.map((x) => <Row key={x.key} to={`/ayarlar/${x.key}`} title={x.name} sub={x.desc} right="›" />)}</Card>{!admin && <p className="muted">Ayarları yalnızca yönetici değiştirebilir.</p>}</Page>;
  if (s.key === 'kullanici') return <Users />;
  return <Section key={s.key} s={s} admin={admin} />;
}

function Section({ s, admin }: { s: (typeof SECTIONS)[number]; admin: boolean }) {
  const q = useGet<Settings>('/settings');
  const [sub, open] = useSub();
  const send = useSend('Ayarlar kaydedildi');
  if (sub === 'duzenle' && q.data) return <FormPage title={`${s.name} ayarları`} busy={send.isPending} onClose={() => open(null)} initial={q.data} fields={s.fields.map((f) => FIELD[f])}
    onSubmit={(v) => send.mutate({ path: '/settings', method: 'PUT', body: { ...q.data, ...v, companyName: v.companyName ?? q.data.companyName } }, { onSuccess: () => open(null) })} />;
  const [kind, id] = (sub ?? '').split(':');
  if (s.lists.includes(kind as DefinitionKind)) return <DefinitionForm kind={kind as DefinitionKind} id={id} onClose={() => open(null)} />;
  return (
    <Page title={`${s.name} ayarları`} back="/ayarlar" narrow>
      {s.fields.length > 0 && <Card title="Değerler" action={admin && <button className="btn small" onClick={() => open('duzenle')}>Değiştir</button>}><Loaded q={q}>{(d) => s.fields.map((f) => <Row key={f} title={FIELD[f].label.replace(/ \(.*\)$/, '')} sub={FIELD[f].hint} right={FIELD[f].read(d)} />)}</Loaded></Card>}
      {s.lists.map((k) => <DefinitionList key={k} kind={k} admin={admin} onOpen={(x) => open(`${k}:${x}`)} />)}
      {s.key === 'proje' && <Card title="Yeni planların başlangıç hali"><p>Aşamalar, ekip, çalışma günleri ve varsayımlar plandan plana kopyalanır. Beğendiğiniz bir <Link to="/planlar"><u>planı açıp</u></Link> Varsayımlar sekmesinden "Yeni planlar böyle başlasın" deyin.</p></Card>}
    </Page>
  );
}

function DefinitionList({ kind, admin, onOpen }: { kind: DefinitionKind; admin: boolean; onOpen: (id: string) => void }) {
  const { all } = useDefs(kind);
  return (
    <Card title={LIST[kind][0]} sub={LIST[kind][1]} action={admin && <button className="btn small" onClick={() => onOpen('yeni')}>Ekle</button>}>
      {all.map((d) => <Row key={d.id} onClick={admin ? () => onOpen(String(d.id)) : undefined} faded={!d.active} title={d.name} sub={[!d.active && 'Pasif', d.behavior === 'REPAIR' && 'Arıza olarak sayılır', d.behavior === 'MAINTENANCE' && 'Sonraki bakım tarihini ilerletir'].filter(Boolean).join(', ')} right={admin && '›'} />)}
      {!all.length && <p className="muted">Liste boş.</p>}
    </Card>
  );
}

function DefinitionForm({ kind, id, onClose }: { kind: DefinitionKind; id: string; onClose: () => void }) {
  const { all, ready } = useDefs(kind);
  const send = useSend<Definition>('Kaydedildi');
  const d = all.find((x) => String(x.id) === id);
  if (!ready) return null;
  return <FormPage title={d ? d.name : 'Yeni ekle'} sub={LIST[kind][0]} busy={send.isPending} onClose={onClose} initial={d ?? { active: true, sort: (all[all.length - 1]?.sort ?? 0) + 1, behavior: 'OTHER' }}
    fields={[{ name: 'name', label: 'Ad', required: true }, ...(kind === 'TICKET_TYPE' ? [{ name: 'behavior', label: 'Program bunu nasıl değerlendirsin?', type: 'select' as const, options: [{ value: 'REPAIR', label: 'Arıza: cihazın arıza sıklığına sayılır' }, { value: 'MAINTENANCE', label: 'Bakım: kapanınca sonraki bakım tarihi ilerler' }, { value: 'OTHER', label: 'Diğer' }] }] : []),
      { name: 'sort', label: 'Listedeki sırası', type: 'int', required: true }, { name: 'active', label: 'Aktif', type: 'check', hint: 'Pasif olan yeni kayıtlarda seçilemez, eski kayıtlarda görünür.' }]}
    extra={d && !d.used && <div className="actions"><ConfirmButton className="btn danger" label="Sil" confirm="Sil" question={`"${d.name}" silinsin mi?`} onConfirm={() => send.mutate({ path: `/definitions/${d.id}`, method: 'DELETE' }, { onSuccess: onClose })} /></div>}
    onSubmit={(v) => send.mutate({ path: d ? `/definitions/${d.id}` : '/definitions', method: d ? 'PUT' : 'POST', body: { kind, ...v } }, { onSuccess: onClose })} />;
}

function Users() {
  const list = useGet<User[]>('/users');
  const [sub, open] = useSub();
  const send = useSend('Kullanıcı kaydedildi');
  const user = list.data?.find((u) => String(u.id) === sub);
  if (sub && list.data) return <FormPage title={user ? user.fullName : 'Yeni kullanıcı'} busy={send.isPending} onClose={() => open(null)} initial={user ?? { role: 'TECHNICIAN', active: true }}
    fields={[{ name: 'fullName', label: 'Ad soyad', required: true }, { name: 'username', label: 'Kullanıcı adı', required: true, half: true }, { name: 'role', label: 'Rol', type: 'select', half: true, options: ['TECHNICIAN', 'OFFICE', 'ADMIN'].map((v) => ({ value: v, label: T[v] })), hint: 'Teknisyen yalnızca servis kayıtlarını görür.' }, { name: 'password', label: 'Şifre', type: 'password', required: !user, hint: user ? 'Değiştirmeyecekseniz boş bırakın.' : 'En az 8 karakter.' }, { name: 'active', label: 'Aktif', type: 'check' }]}
    onSubmit={(v) => send.mutate({ path: user ? `/users/${user.id}` : '/users', method: user ? 'PUT' : 'POST', body: v }, { onSuccess: () => open(null) })} />;
  return <Page title="Kullanıcılar" back="/ayarlar" narrow action={<button className="btn primary small" onClick={() => open('yeni')}>Yeni</button>}><Loaded q={list}>{(r) => <Card>{r.map((u) => <Row key={u.id} onClick={() => open(String(u.id))} faded={!u.active} title={u.fullName} sub={u.username} right={<small>{T[u.role]}</small>} />)}</Card>}</Loaded></Page>;
}
