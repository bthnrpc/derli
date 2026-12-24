import { useEffect, useState } from 'react';
import { Link, useNavigate, useParams } from 'react-router-dom';
import { type ProductOption, useDefs, useGet, useSend, useMay } from '../api';
import { day, money, num, parseNumber } from '../format';
import { Dropdown } from '../select';
import { Card, ConfirmButton, Loaded, Page, Picker, Table } from '../ui';

interface PriceList { id: number; name: string; note: string | null; active: boolean; customers: number; items: number }
export interface PriceItem { id?: number; productId: number | null; productName?: string | null; typeId: number | null; typeName?: string | null; minQty: number; fixedPrice: number | null; discountPct: number | null; fromDay: string | null; toDay: string | null }
interface Detail { list: PriceList; items: PriceItem[] }

/**
 * Listeden fiyat: önce ürüne özel kural, sonra ürün türüne, sonra bütün ürünlere uygulanan; aynı düzeyde en büyük "en az adet"i tutan.
 * Kural sabit fiyat ya da ürünün liste fiyatından yüzde indirim verir. Kural yoksa null döner (ürünün kendi fiyatı geçerlidir).
 */
export function listPrice(items: PriceItem[], product: { id: number; typeId?: number | null; salePrice: number }, qty: number): number | null {
  const rank = (i: PriceItem) => (i.productId === product.id ? 3 : i.typeId != null && i.typeId === product.typeId ? 2 : i.productId == null && i.typeId == null ? 1 : 0);
  const best = items.filter((i) => rank(i) > 0 && i.minQty <= qty).sort((a, b) => rank(b) - rank(a) || b.minQty - a.minQty)[0];
  if (!best) return null;
  return best.fixedPrice != null ? best.fixedPrice : Math.round(product.salePrice * (100 - (best.discountPct ?? 0))) / 100;
}

/** Fiyat listeleri: müşteriye bağlanan özel fiyat ve indirim kuralları. Satış uygulamasının "Fiyat listeleri" özelliği açıkken görünür. */
export function PriceLists() {
  const edits = useMay('satis.fiyat');
  const q = useGet<PriceList[]>('/price-lists');
  return (
    <Page title="Fiyat listeleri" action={edits && <Link className="btn small primary" to="/fiyat-listeleri/yeni">Yeni fiyat listesi</Link>}>
      <Loaded q={q}>{(rows) => <Table rows={rows} rowKey={(l) => l.id} to={(l) => `/fiyat-listeleri/${l.id}`} faded={(l) => !l.active} empty="Fiyat listesi yok. Bayiye, okula ya da toplu alıma özel fiyat vermek için bir liste açıp müşteriye bağlayın."
        columns={[{ head: 'Liste', cell: (l) => <>{l.name}{l.note && <small>{l.note}</small>}</>, sort: (l) => l.name }, { head: 'Kural', num: true, cell: (l) => num(l.items), sort: (l) => l.items },
          { head: 'Bağlı müşteri', num: true, cell: (l) => num(l.customers), sort: (l) => l.customers }, { head: 'Durum', cell: (l) => <span className={`badge ${l.active ? 'green' : 'gray'}`}>{l.active ? 'Açık' : 'Pasif'}</span> }]}
        phone={(l) => ({ title: l.name, sub: `${l.items} kural, ${l.customers} müşteri`, right: <span className={`badge ${l.active ? 'green' : 'gray'}`}>{l.active ? 'Açık' : 'Pasif'}</span> })} />}</Loaded>
    </Page>
  );
}

interface Row { key: number; scope: 'all' | 'product' | 'type'; productId: number | null; typeId: number | null; minQty: string; mode: 'fixed' | 'discount'; value: string; fromDay: string; toDay: string }
let seq = 0;
const blank = (): Row => ({ key: ++seq, scope: 'product', productId: null, typeId: null, minQty: '', mode: 'fixed', value: '', fromDay: '', toDay: '' });

export function PriceListPage() {
  const { id } = useParams();
  const navigate = useNavigate();
  const isNew = id === 'yeni';
  const edits = useMay('satis.fiyat');
  const q = useGet<Detail>(`/price-lists/${id}`, !isNew);
  const products = useGet<ProductOption[]>('/lookup/products').data ?? [];
  const types = useDefs('PRODUCT_TYPE');
  const send = useSend<Detail>('Fiyat listesi kaydedildi');
  const [name, setName] = useState('');
  const [note, setNote] = useState('');
  const [active, setActive] = useState(true);
  const [rows, setRows] = useState<Row[]>(() => [blank()]);
  useEffect(() => {
    if (!q.data) return;
    setName(q.data.list.name);
    setNote(q.data.list.note ?? '');
    setActive(q.data.list.active);
    setRows(q.data.items.map((i) => ({ key: ++seq, scope: i.productId ? 'product' : i.typeId ? 'type' : 'all', productId: i.productId, typeId: i.typeId, minQty: i.minQty ? String(i.minQty).replace('.', ',') : '',
      mode: i.fixedPrice != null ? 'fixed' : 'discount', value: String(i.fixedPrice ?? i.discountPct ?? '').replace('.', ','), fromDay: i.fromDay ?? '', toDay: i.toDay ?? '' })));
  }, [q.data]);
  if (!isNew && !q.data) return <Page title="Fiyat listesi" back="/fiyat-listeleri"><Loaded q={q}>{() => null}</Loaded></Page>;
  const patch = (key: number, p: Partial<Row>) => setRows((x) => x.map((r) => (r.key === key ? { ...r, ...p } : r)));
  const items = rows.map((r) => ({ productId: r.scope === 'product' ? r.productId : null, typeId: r.scope === 'type' ? r.typeId : null, minQty: parseNumber(r.minQty) ?? 0,
    fixedPrice: r.mode === 'fixed' ? parseNumber(r.value) : null, discountPct: r.mode === 'discount' ? parseNumber(r.value) : null, fromDay: r.fromDay || null, toDay: r.toDay || null }));
  const valid = !!name.trim() && rows.every((r, n) => (r.scope !== 'product' || r.productId) && (r.scope !== 'type' || r.typeId) && (items[n].fixedPrice ?? items[n].discountPct) != null);
  return (
    <Page title={isNew ? 'Yeni fiyat listesi' : name || 'Fiyat listesi'} sub={q.data ? `${q.data.list.customers} müşteriye bağlı` : undefined} back="/fiyat-listeleri" narrow>
      <div className="card form">
        <div className="cell field"><label htmlFor="fl-ad">Listenin adı *</label><input id="fl-ad" value={name} maxLength={120} placeholder="Örn. Bayi fiyatları, Okul indirimi" onChange={(e) => setName(e.target.value)} /></div>
        <div className="cell field"><label htmlFor="fl-not">Not</label><input id="fl-not" value={note} maxLength={300} onChange={(e) => setNote(e.target.value)} /></div>
        <label className="check cell"><input type="checkbox" checked={active} onChange={(e) => setActive(e.target.checked)} /><span>Açık<small>Pasif liste satışta fiyat önermez; bağlı müşterilerde ürünün kendi fiyatı geçerli olur.</small></span></label>
      </div>
      <Card title="Kurallar" sub="Önce ürüne özel kural, sonra ürün türü, sonra bütün ürünler geçerlidir; aynı düzeyde en yüksek adedi tutan seçilir">
        {rows.map((r) => {
          const p = products.find((x) => x.id === r.productId);
          return (
            <div className="buy-line" key={r.key}>
              <div className="buy-values">
                <div className="field"><label htmlFor={`s${r.key}`}>Neye uygulanır?</label><Dropdown id={`s${r.key}`} label="Kapsam" value={r.scope} onChange={(v) => patch(r.key, { scope: v as Row['scope'] })} options={[{ id: 'product', label: 'Bir ürün' }, { id: 'type', label: 'Bir ürün türü' }, { id: 'all', label: 'Bütün ürünler' }]} /></div>
                <div className="field"><label htmlFor={`m${r.key}`}>En az adet</label><input id={`m${r.key}`} inputMode="decimal" placeholder="Her adette" value={r.minQty} onChange={(e) => patch(r.key, { minQty: e.target.value })} /></div>
                <div className="field"><label htmlFor={`k${r.key}`}>Ne verilir?</label><Dropdown id={`k${r.key}`} label="Tür" value={r.mode} onChange={(v) => patch(r.key, { mode: v as Row['mode'] })} options={[{ id: 'fixed', label: 'Sabit fiyat (₺)' }, { id: 'discount', label: 'İndirim (%)' }]} /></div>
                <button className="btn small quiet" onClick={() => setRows((x) => x.filter((y) => y.key !== r.key))}>Sil</button>
              </div>
              {r.scope === 'product' && <Picker label="Ürün" options={products.map((x) => ({ id: x.id, label: x.label, hint: money(x.salePrice) }))} value={r.productId} onChange={(v) => patch(r.key, { productId: v })} />}
              {r.scope === 'type' && <div className="field"><label htmlFor={`t${r.key}`}>Ürün türü *</label><Dropdown id={`t${r.key}`} label="Ürün türü" value={r.typeId} onChange={(v) => patch(r.key, { typeId: Number(v) })} options={types.all.map((d) => ({ id: d.id, label: d.name }))} /></div>}
              <div className="buy-values">
                <div className="field"><label htmlFor={`v${r.key}`}>{r.mode === 'fixed' ? 'Fiyat (₺, KDV hariç) *' : 'İndirim oranı (%) *'}</label><input id={`v${r.key}`} inputMode="decimal" value={r.value} onChange={(e) => patch(r.key, { value: e.target.value })} />
                  {p && r.mode === 'fixed' && <small>Liste fiyatı {money(p.salePrice)}</small>}{p && r.mode === 'discount' && parseNumber(r.value) != null && <small>{money(p.salePrice)} yerine {money(p.salePrice * (1 - (parseNumber(r.value) ?? 0) / 100))}</small>}</div>
                <div className="field"><label htmlFor={`f${r.key}`}>Başlangıç</label><input id={`f${r.key}`} type="date" value={r.fromDay} onChange={(e) => patch(r.key, { fromDay: e.target.value })} /></div>
                <div className="field"><label htmlFor={`b${r.key}`}>Bitiş</label><input id={`b${r.key}`} type="date" value={r.toDay} onChange={(e) => patch(r.key, { toDay: e.target.value })} />{(r.fromDay || r.toDay) && <small>{r.fromDay ? day(r.fromDay) : 'başından'} - {r.toDay ? day(r.toDay) : 'süresiz'}</small>}</div>
              </div>
            </div>
          );
        })}
        {!rows.length && <p className="muted">Kural yok; liste hiçbir fiyatı değiştirmez.</p>}
        <div className="actions"><button className="btn" onClick={() => setRows((x) => [...x, blank()])}>Kural ekle</button></div>
      </Card>
      <p className="muted">Listeyi müşteriye bağlamak için müşterinin sayfasındaki "Fiyat listesi" kutusunu kullanın. Satışta fiyat listeden önerilir, satırda değiştirilebilir; kaydedilmiş satışın fiyatı sonradan değişmez.</p>
      {edits && q.data && q.data.list.customers === 0 && <div className="actions"><ConfirmButton className="btn danger" label="Listeyi sil" confirm="Sil" disabled={send.isPending} question={`${name} silinsin mi?`} onConfirm={() => send.mutate({ path: `/price-lists/${id}`, method: 'DELETE' }, { onSuccess: () => navigate('/fiyat-listeleri', { replace: true }) })} /></div>}
      {!edits && <p className="muted">Fiyat listelerini değiştirme yetkiniz yok; yalnızca görebilirsiniz.</p>}
      <div className="dock" hidden={!edits}><button className="btn primary" disabled={!valid || send.isPending || !edits} onClick={() => send.mutate({ path: isNew ? '/price-lists' : `/price-lists/${id}`, method: isNew ? 'POST' : 'PUT', body: { name, note: note || null, active, items } },
        { onSuccess: (r) => navigate(`/fiyat-listeleri/${r.list.id}`, { replace: true }) })}>{send.isPending ? 'Kaydediliyor…' : 'Kaydet'}</button></div>
    </Page>
  );
}
