import { useState } from 'react';
import { type Level, type Role, useGet, useSend } from '../api';
import { T } from '../format';
import { Dropdown } from '../select';
import { Card, ConfirmButton, Loaded, Page, Row, useSub } from '../ui';

export interface RoleDef { id: number; name: string; kind: Role; builtIn: boolean; permissions: Record<string, Level>; users: number }

/** Alan adları ve o alanda neyin açıldığı. Sıra, yetki tablosundaki sıradır. */
const AREAS: [string, string, string][] = [
  ['musteri', 'Müşteriler', 'Müşteri kartı, bakiye ve hareketler'],
  ['servis', 'Teknik servis', 'Servis kayıtları, atölye, cihazlar, sözleşmeler'],
  ['stok', 'Stok', 'Ürünler, giriş ve sayım'],
  ['satis', 'Satış', 'Teklif, satış, fatura'],
  ['satinalma', 'Satınalma', 'Alış faturası, tedarikçi'],
  ['finans', 'Finans', 'Kasa, banka, çek, kazanç, muhasebe'],
  ['proje', 'Projeler', 'Proje, iş, plan ve şablon'],
  ['ik', 'İnsan kaynakları', 'Çalışan, mesai, izin'],
];
/** Rolün türü kayıt düzeyini belirler ve hangi alanların açılabileceğini sınırlar. */
const KINDS: [Role, string, string[]][] = [
  ['OFFICE', 'Ofis: açık alanlardaki bütün kayıtları görür', AREAS.map(([a]) => a)],
  ['TECHNICIAN', 'Teknisyen: yalnız kendine atanan servisleri, üyesi olduğu projeleri, kendi mesaisini görür', ['servis', 'proje', 'ik']],
  ['MEMBER', 'Çalışan: yalnız üyesi olduğu projeleri ve kendi mesaisini görür', ['proje', 'ik']],
  ['ADMIN', 'Yönetici: her şeyi görür, ayarları ve kullanıcıları yönetir', AREAS.map(([a]) => a)],
];
const LEVELS: [Level, string][] = [['NONE', 'Görmez'], ['READ', 'Görür'], ['WRITE', 'Düzenler'], ['FULL', 'Siler']];
const summary = (r: RoleDef) => r.kind === 'ADMIN' ? 'Her şey' : AREAS.filter(([a]) => r.permissions[a] !== 'NONE').map(([a, n]) => (r.permissions[a] === 'READ' ? `${n} (görür)` : r.permissions[a] === 'WRITE' ? `${n} (silemez)` : n)).join(', ') || 'Hiçbir alan açık değil';

export function Roles() {
  const list = useGet<RoleDef[]>('/roles');
  const [sub, open] = useSub();
  const role = list.data?.find((r) => String(r.id) === sub);
  if (sub && list.data) return <RoleForm key={sub} role={role} onClose={() => open(null)} />;
  return (
    <Page title="Roller ve yetkiler" sub="Her kullanıcının bir rolü vardır. Rol, hangi bölümü görüp hangisini değiştirebileceğini belirler." back="/ayarlar" narrow action={<button className="btn primary small" onClick={() => open('yeni')}>Yeni rol</button>}>
      <Loaded q={list}>{(r) => <Card>{r.map((x) => <Row key={x.id} onClick={() => open(String(x.id))} title={<>{x.name}{x.builtIn && <small className="muted"> · hazır rol</small>}</>} sub={summary(x)} right={<small>{x.users} kullanıcı</small>} />)}</Card>}</Loaded>
    </Page>
  );
}

function RoleForm({ role, onClose }: { role?: RoleDef; onClose: () => void }) {
  const send = useSend(role ? 'Rol kaydedildi' : 'Rol eklendi');
  const [name, setName] = useState(role?.name ?? '');
  const [kind, setKind] = useState<Role>(role?.kind ?? 'OFFICE');
  const [perm, setPerm] = useState<Record<string, Level>>(role?.permissions ?? Object.fromEntries(AREAS.map(([a]) => [a, 'NONE'])));
  const [error, setError] = useState('');
  const locked = !!role?.builtIn;
  const allowed = KINDS.find(([k]) => k === kind)![2];
  const save = () => {
    if (!name.trim()) return setError('Rol adı boş bırakılamaz');
    send.mutate({ path: role ? `/roles/${role.id}` : '/roles', method: role ? 'PUT' : 'POST', body: { name, kind, permissions: perm } }, { onSuccess: onClose, onError: (e) => setError(e.message) });
  };
  return (
    <Page title={role ? role.name : 'Yeni rol'} sub={locked ? 'Hazır rol değiştirilemez. Farklı bir yetki için yeni rol ekleyin.' : undefined} onBack={onClose} narrow>
      <section className="card form">
        <div className="field cell half"><label htmlFor="rol-ad">Rol adı</label><input id="rol-ad" value={name} disabled={locked} maxLength={80} onChange={(e) => setName(e.target.value)} placeholder="Örnek: Depo sorumlusu" /></div>
        <div className="field cell half"><span className="label">Tür</span><Dropdown label="Tür" disabled={locked} value={kind} onChange={(v) => setKind(v as Role)} options={KINDS.map(([k]) => ({ id: k, label: T[k] }))} /></div>
        <p className="cell muted">{KINDS.find(([k]) => k === kind)![1]}</p>
      </section>
      {kind !== 'ADMIN' && (
        <Card title="Bölüm yetkileri" sub="Görür: açar ama değiştiremez. Düzenler: ekler ve değiştirir. Siler: ayrıca siler ve iptal eder.">
          {AREAS.filter(([a]) => allowed.includes(a)).map(([a, n, d]) => (
            <div key={a} className="row perm">
              <span className="row-main"><span className="row-title">{n}</span><span className="row-sub">{a === 'ik' && kind !== 'OFFICE' ? 'Kendi mesaisi ve izinleri' : d}</span></span>
              <span className="seg" role="group" aria-label={n}>{LEVELS.map(([l, t]) => <button key={l} type="button" disabled={locked} aria-pressed={(perm[a] ?? 'NONE') === l} onClick={() => setPerm({ ...perm, [a]: l })}>{t}</button>)}</span>
            </div>
          ))}
        </Card>
      )}
      {role && !locked && <div className="actions"><ConfirmButton className="btn danger" label="Rolü sil" confirm="Sil" question={`"${role.name}" rolü silinsin mi?`} onConfirm={() => send.mutate({ path: `/roles/${role.id}`, method: 'DELETE' }, { onSuccess: onClose })} /></div>}
      {!locked && <div className="dock">{error && <p className="form-error" role="alert">{error}</p>}<button className="btn" onClick={onClose}>Vazgeç</button><button className="btn primary" disabled={send.isPending} onClick={save}>Kaydet</button></div>}
    </Page>
  );
}
