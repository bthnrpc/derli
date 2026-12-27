import { useState } from 'react';
import { Link, useParams } from 'react-router-dom';
import { type Me, useGet, useMay, useSend } from '../api';
import { money, num, parseNumber } from '../format';
import { Dropdown } from '../select';
import { Card, FormPage, Loaded, Page, Row, Stat, Table, useSub } from '../ui';
import { useFeature } from './Partials';

interface Depot { id: number; branchId: number; branchName: string | null; name: string; main: boolean; active: boolean; products: number; value: number | null; users: string | null }
interface DepotDetail { depot: Depot; lines: { productId: number; sku: string; name: string; unit: string; qty: number }[]; userIds: number[] }
interface Share { warehouseId: number; name: string; qty: number }

/** Depolar: şubenin içindeki stok yerleri. Yalnızca "Depolar" özelliği açıkken menüde çıkar. */
export function Depots() {
  const q = useGet<Depot[]>('/depots');
  const [sub, open] = useSub();
  const send = useSend('Depo açıldı');
  if (sub === 'yeni') return <FormPage title="Yeni depo" busy={send.isPending} onClose={() => open(null)} fields={[{ name: 'name', label: 'Deponun adı', required: true, hint: 'Örn. Mağaza, Arka depo, Servis aracı 1. Depo, seçili şubede açılır.' }]}
    onSubmit={(v) => send.mutate({ path: '/depots', body: v }, { onSuccess: () => open(null) })} />;
  return (
    <Page title="Depolar" action={<button className="btn primary small" onClick={() => open('yeni')}>Yeni depo</button>}>
      <Loaded q={q}>{(rows) => <Table rows={rows} rowKey={(d) => d.id} to={(d) => `/depolar/${d.id}`} faded={(d) => !d.active} empty="Depo yok."
        columns={[{ head: 'Depo', cell: (d) => <>{d.name} {d.main && <span className="badge gray">Ana depo</span>}</>, text: (d) => d.name }, ...(rows.some((d) => d.branchName) ? [{ head: 'Şube', cell: (d: Depot) => d.branchName ?? '', text: (d: Depot) => d.branchName ?? '' }] : []),
          { head: 'Ürün çeşidi', num: true, cell: (d) => num(d.products), text: (d) => d.products }, ...(rows.some((d) => d.value != null) ? [{ head: 'Stok değeri', num: true, cell: (d: Depot) => money(d.value ?? 0), text: (d: Depot) => d.value ?? 0 }] : []),
          { head: 'Bu depodan çalışanlar', cell: (d) => d.users ?? '', text: (d) => d.users ?? '' }]}
        phone={(d) => ({ title: d.name, sub: [d.branchName, d.users].filter(Boolean).join(', ') || (d.main ? 'Ana depo' : ''), right: `${num(d.products)} ürün` })} />}</Loaded>
      <p className="muted">Giriş ve çıkışta depo sorulmaz: işlemi yapan kişinin deposu, yoksa şubenin ana deposu kullanılır. Çıkışta o depoda yoksa şubenin diğer depolarından düşülür.</p>
    </Page>
  );
}

export function DepotPage() {
  const { id } = useParams();
  const q = useGet<DepotDetail>(`/depots/${id}`);
  const me = useGet<Me>('/auth/me').data;
  const admin = me?.role === 'ADMIN';
  const users = useGet<{ id: number; name: string; warehouseId: number | null }[]>('/depots/users', admin).data ?? [];
  const [sub, open] = useSub();
  const send = useSend('Kaydedildi');
  const d = q.data;
  if (!d) return <Page title="Depo" back="/depolar"><Loaded q={q}>{() => null}</Loaded></Page>;
  const w = d.depot;
  const close = { onSuccess: () => open(null) };
  if (sub === 'duzenle') return <FormPage title="Depoyu düzenle" sub={w.name} busy={send.isPending} onClose={() => open(null)} initial={w}
    fields={[{ name: 'name', label: 'Deponun adı', required: true }, { name: 'active', label: 'Kullanımda', type: 'check', hint: 'Kullanımdan kaldırılan depoya giriş yapılmaz. İçinde ürün olan depo ve ana depo kaldırılamaz.' }]}
    onSubmit={(v) => send.mutate({ path: `/depots/${w.id}`, method: 'PUT', body: v }, close)} />;
  if (sub === 'kisiler') return <FormPage title="Bu depodan çalışanlar" sub={w.name} busy={send.isPending} onClose={() => open(null)} initial={{ userIds: d.userIds }}
    fields={[{ name: 'userIds', label: 'Kullanıcılar', type: 'multi', pick: users.map((u) => ({ id: u.id, label: u.name })) }]}
    extra={<p className="muted">Seçilen kullanıcıların yaptığı stok girişi ve çıkışı (satış, servis parçası, alış) önce bu depoya işlenir. Bir kullanıcı tek depoda çalışır.</p>}
    onSubmit={(v) => send.mutate({ path: `/depots/${w.id}/users`, method: 'PUT', body: v }, close)} />;
  return (
    <Page title={w.name} sub={[w.branchName, w.main && 'Ana depo', !w.active && 'Kullanımda değil'].filter(Boolean).join(', ') || undefined} back="/depolar" action={<button className="btn small" onClick={() => open('duzenle')}>Düzenle</button>}>
      <div className="stats"><Stat label="Ürün çeşidi" value={num(w.products)} />{w.value != null && <Stat label="Stok değeri" value={money(w.value)} hint="Ortalama maliyetle" />}</div>
      <div className="grid main">
        <Table rows={d.lines} rowKey={(l) => l.productId} to={(l) => `/stok/${l.productId}`} csv={`depo-${w.name}`} empty="Bu depoda ürün yok."
          columns={[{ head: 'Ürün', cell: (l) => l.name, text: (l) => l.name, sort: (l) => l.name }, { head: 'Stok kodu', cell: (l) => l.sku, text: (l) => l.sku, sort: (l) => l.sku }, { head: 'Miktar', num: true, cell: (l) => `${num(l.qty)} ${l.unit}`, text: (l) => l.qty, sort: (l) => l.qty }]}
          phone={(l) => ({ title: l.name, sub: l.sku, right: `${num(l.qty)} ${l.unit}` })} />
        <div className="stack">
          <Card title="Bu depodan çalışanlar" sub="Onların giriş ve çıkışı önce bu depoya işlenir" action={admin && <button className="btn small" onClick={() => open('kisiler')}>Değiştir</button>}>
            {w.users ? <p className="pad">{w.users}</p> : <p className="muted">Kimse seçilmedi.</p>}
          </Card>
          <Card><p className="muted">Ürünü başka depoya aktarmak ya da bu depoyu saymak için ürünün sayfasındaki "Depolara göre stok" kutusunu kullanın. Barkodla toplu sayım <Link to="/stok/sayim"><u>Barkodla sayım</u></Link> ekranındadır.</p></Card>
        </div>
      </div>
    </Page>
  );
}

/** Ürün sayfasındaki depo dağılımı: depolar arası transfer ve depo sayımı. Yalnızca "Depolar" özelliği açıkken ve birden çok depo varken görünür. */
export function DepotCard({ productId, unit }: { productId: number; unit: string }) {
  const on = useFeature('depo');
  const q = useGet<Share[]>(`/depots/product/${productId}`, on);
  const mayMove = useMay('stok.hareket');
  const [form, setForm] = useState<'' | 'transfer' | 'sayim'>('');
  const [from, setFrom] = useState<number | null>(null);
  const [to, setTo] = useState<number | null>(null);
  const [qty, setQty] = useState('');
  const [note, setNote] = useState('');
  const send = useSend('Kaydedildi');
  const rows = q.data ?? [];
  if (!on || rows.length < 2) return null;
  const done = { onSuccess: () => { setForm(''); setQty(''); setNote(''); } };
  const n = parseNumber(qty);
  const opts = rows.map((r) => ({ id: r.warehouseId, label: `${r.name} (${num(r.qty)} ${unit})` }));
  return (
    <Card title="Depolara göre stok" action={mayMove && !form && <><button className="btn small" onClick={() => { setForm('sayim'); setFrom(rows[0].warehouseId); }}>Depo sayımı</button> <button className="btn small" onClick={() => { setForm('transfer'); setFrom(rows.find((r) => r.qty > 0)?.warehouseId ?? null); setTo(null); }}>Aktar</button></>}>
      {!form && rows.map((r) => <Row key={r.warehouseId} to={`/depolar/${r.warehouseId}`} title={r.name} right={`${num(r.qty)} ${unit}`} />)}
      {form === 'transfer' && <div className="pad stack">
        <div className="field"><label htmlFor="dt-from">Hangi depodan?</label><Dropdown id="dt-from" label="Gönderen depo" value={from} onChange={(v) => setFrom(Number(v))} options={opts} /></div>
        <div className="field"><label htmlFor="dt-to">Hangi depoya?</label><Dropdown id="dt-to" label="Alan depo" value={to} onChange={(v) => setTo(Number(v))} options={opts.filter((o) => o.id !== from)} /></div>
        <div className="field"><label htmlFor="dt-qty">Miktar ({unit})</label><input id="dt-qty" inputMode="decimal" value={qty} onChange={(e) => setQty(e.target.value)} /></div>
        <div className="field"><label htmlFor="dt-note">Not</label><input id="dt-note" value={note} maxLength={500} onChange={(e) => setNote(e.target.value)} /></div>
        <div className="actions"><button className="btn" onClick={() => setForm('')}>Vazgeç</button><button className="btn primary" disabled={!from || !to || !n || send.isPending} onClick={() => send.mutate({ path: '/depots/transfer', body: { productId, fromId: from, toId: to, qty: n, note: note || null } }, done)}>Aktar</button></div>
      </div>}
      {form === 'sayim' && <div className="pad stack">
        <div className="field"><label htmlFor="ds-w">Hangi depo sayıldı?</label><Dropdown id="ds-w" label="Depo" value={from} onChange={(v) => setFrom(Number(v))} options={opts} /></div>
        <div className="field"><label htmlFor="ds-qty">Sayılan miktar ({unit})</label><input id="ds-qty" inputMode="decimal" value={qty} onChange={(e) => setQty(e.target.value)} /></div>
        <div className="field"><label htmlFor="ds-note">Neden *</label><input id="ds-note" value={note} maxLength={500} onChange={(e) => setNote(e.target.value)} /></div>
        <div className="actions"><button className="btn" onClick={() => setForm('')}>Vazgeç</button><button className="btn primary" disabled={!from || n == null || !note.trim() || send.isPending} onClick={() => send.mutate({ path: '/depots/count', body: { productId, warehouseId: from, counted: n, note } }, done)}>Sayımı işle</button></div>
      </div>}
    </Card>
  );
}

/** Depo seçimi gereken yerlerde (barkodla sayım) depo listesi; özellik kapalıysa boş döner ve sayım şubeye yapılır. */
export function useDepots() {
  const on = useFeature('depo');
  return useGet<Depot[]>('/depots', on).data?.filter((d) => d.active) ?? [];
}
