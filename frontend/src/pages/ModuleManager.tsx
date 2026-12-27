import { type Me, useGet, useSend } from '../api';
import { ModuleIcon, MODULES } from '../modules';
import { Card, ConfirmButton, Loaded, Row } from '../ui';

/** allowed: açılabilir. paid: ücretli. neededBy: açık oldukları için bunu kapattırmayan modüller. */
interface ModuleRow { key: string; name: string; desc: string; needs: string[]; paid: boolean; allowed: boolean; open: boolean; neededBy: string[] }
interface Pack { key: string; name: string; desc: string; modules: string[] }
interface ModuleView { modules: ModuleRow[]; packs: Pack[]; host: boolean }
interface Firm { slug: string; name: string; active: boolean; pack: string | null; paidModules: string[] }

/** Sunucudaki modül anahtarının ana ekrandaki uygulaması (simge ve renk için). */
const ICON: Record<string, string> = { stok: 'stok', finans: 'finans', satis: 'satis', satinalma: 'satinalma', servis: 'servis', proje: 'proje', personel: 'mesai', talep: 'talep', firsat: 'firsat', abonelik: 'abonelik', kiralama: 'kiralama', pos: 'pos', destek: 'destek' };

/**
 * Mağaza > Modüller: firmanın yöneticisi modülleri açıp kapatır ya da hazır paket seçer. Bir modül açılınca ihtiyaç duydukları da açılır;
 * başka bir açık modülün ihtiyaç duyduğu modül kapatılamaz. Kapatmak veriyi silmez. Ücretli modül anlaşmaya eklenmeden açılamaz.
 */
export function ModuleManager({ me }: { me: Me }) {
  const q = useGet<ModuleView>('/modules');
  const send = useSend('Uygulamalar güncellendi');
  const admin = me.role === 'ADMIN';
  return (
    <Loaded q={q}>{(v) => {
      const name = (k: string) => v.modules.find((m) => m.key === k)?.name ?? k;
      return (
        <div className="stack">
          <div className="apps">{v.modules.map((m) => {
            // Simge eşlemesi yazılmamış uygulama kendi anahtarıyla aranır; yeni uygulama için bu listeye satır eklemek gerekmez
            const icon = MODULES.find((x) => x.key === (ICON[m.key] ?? m.key));
            return (
              <div key={m.key} className={`card app${m.open ? '' : ' off'}`}>
                {icon && <ModuleIcon m={icon} size={46} />}
                <span className="app-text"><b>{m.name}</b><small>{m.desc}</small>
                  {m.needs.length > 0 && <small>Birlikte açılır: {m.needs.map(name).join(', ')}</small>}
                  {m.open && m.neededBy.length > 0 && <small>Buna ihtiyaç duyan: {m.neededBy.join(', ')}</small>}
                </span>
                <span className="stack" style={{ justifyItems: 'end', gap: 6 }}>
                  <span className={`badge ${m.open ? 'green' : m.allowed ? 'gray' : 'amber'}`}>{m.open ? 'Açık' : m.allowed ? 'Kapalı' : m.paid ? 'Ücretli, anlaşmanızda yok' : 'Sunulmuyor'}</span>
                  {admin && m.allowed && !m.open && <button className="btn small primary" disabled={send.isPending} onClick={() => send.mutate({ path: `/modules/${m.key}`, method: 'PUT', body: { open: true } })}>Aç</button>}
                  {admin && m.open && m.neededBy.length === 0 && <ConfirmButton className="btn small" label="Kapat" confirm="Kapat" disabled={send.isPending}
                    question={`${m.name} kapatılacak: menüden kalkar ve ekranları açılmaz. Kayıtlarınız silinmez; yeniden açınca kaldığı yerden sürer.`} onConfirm={() => send.mutate({ path: `/modules/${m.key}`, method: 'PUT', body: { open: false } })} />}
                </span>
              </div>
            );
          })}</div>
          <FeatureList admin={admin} />
          {admin && <Card title="Hazır paket" sub="Paketteki uygulamalar açılır, diğerleri kapanır. Sonradan tek tek değiştirebilirsiniz; kapanan uygulamanın verisi silinmez.">
            <div className="actions">{v.packs.map((p) => <ConfirmButton key={p.key} className="btn" label={p.name} confirm="Uygula" disabled={send.isPending}
              question={`${p.name}: ${p.desc}. Bu paketin dışındaki uygulamalar kapanacak.`} onConfirm={() => send.mutate({ path: `/modules/packs/${p.key}` })} />)}</div>
          </Card>}
          {!admin && <p className="muted">Uygulamaları yönetici açıp kapatır.</p>}
          {admin && v.host && <Firms rows={v.modules} />}
        </div>
      );
    }}</Loaded>
  );
}

interface Feature { key: string; module: string; name: string; desc: string; available: boolean; open: boolean }

/** Uygulamaların içindeki ek özellikler: ayrı uygulama değildir, sahibi olan uygulama açıkken açılıp kapatılır. Kapalıyken ekranda hiç görünmez. */
function FeatureList({ admin }: { admin: boolean }) {
  const q = useGet<Feature[]>('/features');
  const send = useSend('Özellik güncellendi');
  const rows = (q.data ?? []).filter((f) => f.available);
  if (!rows.length) return null;
  return (
    <Card title="Ek özellikler" sub="Açık uygulamalarınızın içinde, isterseniz açacağınız ekler. Kapatmak veri silmez.">
      {rows.map((f) => <Row key={f.key} title={f.name} sub={f.desc} right={<span className="inline"><span className={`badge ${f.open ? 'green' : 'gray'}`}>{f.open ? 'Açık' : 'Kapalı'}</span>
        {admin && <button className={`btn small${f.open ? '' : ' primary'}`} disabled={send.isPending} onClick={() => send.mutate({ path: `/features/${f.key}`, method: 'PUT', body: { open: !f.open } })}>{f.open ? 'Kapat' : 'Aç'}</button>}</span>} />)}
    </Card>
  );
}

/** Ortak bulutun ana adresinde: firmalar ve anlaşmalarındaki ücretli modüller. */
function Firms({ rows }: { rows: ModuleRow[] }) {
  const q = useGet<Firm[]>('/modules/firms');
  const send = useSend('Anlaşma güncellendi');
  const paid = rows.filter((m) => m.paid);
  return (
    <Card title="Firmalar" sub={paid.length ? 'Firmanın anlaşmasındaki ücretli uygulamalar. İşaret kalkınca uygulama firmada kapanır, verisi durur.' : 'Ücretli uygulama tanımlı değil; bütün uygulamalar her firmaya açık.'}>
      <Loaded q={q}>{(firms) => <>
        {firms.map((f) => (
          <div key={f.slug} className="row"><span className="app-text"><b>{f.name}</b><small>{[f.slug, f.pack, !f.active && 'Kapalı'].filter(Boolean).join(' · ')}</small></span>
            <span className="inline">{paid.map((m) => <label key={m.key} className="check"><input type="checkbox" checked={f.paidModules.includes(m.key)} disabled={send.isPending}
              onChange={(e) => send.mutate({ path: `/modules/firms/${f.slug}`, method: 'PUT', body: { modules: e.target.checked ? [...f.paidModules, m.key] : f.paidModules.filter((k) => k !== m.key) } })} /><span>{m.name}</span></label>)}</span>
          </div>
        ))}
        {!firms.length && <p className="muted">Kayıtlı firma yok.</p>}
      </>}</Loaded>
    </Card>
  );
}
