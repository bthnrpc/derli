import { useState } from 'react';
import { type Level, useGet, useSend } from '../api';
import { Dropdown } from '../select';
import { Card, ConfirmButton, Loaded, Page, Row, useSub } from '../ui';

export interface RoleDef { id: number; name: string; admin: boolean; builtIn: boolean; permissions: Record<string, Level>; perms: string[]; users: number }
interface Area { key: string; name: string; desc: string }
interface Perm { key: string; area: string; name: string; desc: string }
interface Template { name: string; desc: string; levels: Record<string, Level>; perms: string[] }
/** Rol ekranının çizdiği her şey sunucudan gelir: yalnızca açık uygulamaların bölümleri, izinleri ve onlara uygun şablonlar. */
interface Options { areas: Area[]; perms: Perm[]; templates: Template[] }

const LEVELS: [Level, string][] = [['NONE', 'Görmez'], ['READ', 'Görür'], ['WRITE', 'Düzenler'], ['FULL', 'Siler']];
const summary = (r: RoleDef, areas: Area[]) => r.admin ? 'Her şey' : areas.filter((a) => (r.permissions[a.key] ?? 'NONE') !== 'NONE').map((a) => (r.permissions[a.key] === 'READ' ? `${a.name} (görür)` : a.name)).join(', ') || 'Hiçbir bölüm açık değil';

export function Roles() {
  const list = useGet<RoleDef[]>('/roles');
  const options = useGet<Options>('/roles/options');
  const [sub, open] = useSub();
  const role = list.data?.find((r) => String(r.id) === sub);
  if (sub && list.data && options.data) return <RoleForm key={sub} role={role} options={options.data} onClose={() => open(null)} />;
  return (
    <Page title="Roller ve yetkiler" sub="Her kullanıcının bir rolü vardır. Rol, hangi uygulamayı görüp içinde neyi yapabileceğini belirler. Rol verilmeyen hiçbir şey açık değildir." back="/ayarlar" narrow action={<button className="btn primary small" onClick={() => open('yeni')}>Yeni rol</button>}>
      <Loaded q={list}>{(r) => <>
        <Card>{r.map((x) => <Row key={x.id} onClick={() => open(String(x.id))} title={x.name} sub={summary(x, options.data?.areas ?? [])} right={<small>{x.users} kullanıcı</small>} />)}</Card>
        {r.every((x) => x.admin) && <p className="hint">Yönetici dışında rol yok. "Yeni rol" ile ekleyin; açık uygulamalarınıza göre hazır şablonlar önerilir, istediğiniz gibi değiştirirsiniz.</p>}
      </>}</Loaded>
    </Page>
  );
}

function RoleForm({ role, options, onClose }: { role?: RoleDef; options: Options; onClose: () => void }) {
  const send = useSend(role ? 'Rol kaydedildi' : 'Rol eklendi');
  const [name, setName] = useState(role?.name ?? '');
  const [level, setLevel] = useState<Record<string, Level>>(role?.permissions ?? {});
  const [perms, setPerms] = useState<string[]>(role?.perms ?? []);
  const [template, setTemplate] = useState('');
  const [error, setError] = useState('');
  const locked = !!role?.admin;
  const of = (a: string) => level[a] ?? 'NONE';
  const start = (n: string) => {
    const t = options.templates.find((x) => x.name === n);
    if (!t) return;
    setTemplate(n);
    setLevel(t.levels);
    setPerms(t.perms);
    if (!name.trim() || options.templates.some((x) => x.name === name)) setName(t.name);
  };
  const save = () => {
    if (!name.trim()) return setError('Rol adı boş bırakılamaz');
    const permissions = Object.fromEntries(options.areas.map((a) => [a.key, of(a.key)]));
    send.mutate({ path: role ? `/roles/${role.id}` : '/roles', method: role ? 'PUT' : 'POST', body: { name, permissions, perms: perms.filter((p) => of(p.split('.')[0]) !== 'NONE') } }, { onSuccess: onClose, onError: (e) => setError(e.message) });
  };
  return (
    <Page title={role ? role.name : 'Yeni rol'} sub={locked ? 'Yönetici her şeyi görür, ayarları ve kullanıcıları yönetir. Bu rol değiştirilemez.' : undefined} onBack={onClose} narrow>
      {!locked && (
        <section className="card form">
          <div className="field cell half"><label htmlFor="rol-ad">Rol adı</label><input id="rol-ad" value={name} maxLength={80} onChange={(e) => setName(e.target.value)} placeholder="Örnek: Depo sorumlusu" /></div>
          {!role && <div className="field cell half"><span className="label">Şablondan başla</span><Dropdown label="Şablon" placeholder="Boş başla" value={template || null} onChange={(v) => start(String(v))} options={options.templates.map((t) => ({ id: t.name, label: t.name, hint: t.desc }))} /></div>}
          {!role && <p className="cell muted">{options.templates.find((t) => t.name === template)?.desc ?? 'Yeni rol hiçbir yetkiyle başlamaz. Şablon yalnızca aşağıdaki seçimleri doldurur; kaydetmeden önce değiştirebilirsiniz.'}</p>}
        </section>
      )}
      {!locked && (
        <Card title="Uygulama yetkileri" sub="Görür: açar ama değiştiremez. Düzenler: ekler ve değiştirir. Siler: ayrıca siler ve iptal eder. Altındaki kutular o uygulamanın içindeki özel izinlerdir.">
          {options.areas.map((a) => {
            const own = options.perms.filter((p) => p.area === a.key);
            return (
              <div key={a.key} className="perm-area">
                <div className="row perm">
                  <span className="row-main"><span className="row-title">{a.name}</span><span className="row-sub">{a.desc}</span></span>
                  <span className="seg" role="group" aria-label={a.name}>{LEVELS.map(([l, t]) => <button key={l} type="button" aria-pressed={of(a.key) === l} onClick={() => setLevel({ ...level, [a.key]: l })}>{t}</button>)}</span>
                </div>
                {of(a.key) !== 'NONE' && own.length > 0 && (
                  <div className="perm-list">
                    {own.map((p) => (
                      <label key={p.key} className="check-row"><input type="checkbox" checked={perms.includes(p.key)} onChange={(e) => setPerms(e.target.checked ? [...perms, p.key] : perms.filter((x) => x !== p.key))} /><span>{p.name}{p.desc && <small>{p.desc}</small>}</span></label>
                    ))}
                  </div>
                )}
              </div>
            );
          })}
        </Card>
      )}
      {role && !locked && <div className="actions"><ConfirmButton className="btn danger" label="Rolü sil" confirm="Sil" question={`"${role.name}" rolü silinsin mi?`} onConfirm={() => send.mutate({ path: `/roles/${role.id}`, method: 'DELETE' }, { onSuccess: onClose, onError: (e) => setError(e.message) })} /></div>}
      {!locked && <div className="dock">{error && <p className="form-error" role="alert">{error}</p>}<button className="btn" onClick={onClose}>Vazgeç</button><button className="btn primary" disabled={send.isPending} onClick={save}>Kaydet</button></div>}
    </Page>
  );
}
