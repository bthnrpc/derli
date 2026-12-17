import { useState } from 'react';
import { Link, useNavigate, useParams } from 'react-router-dom';
import { type Product, type Settings, type StockMove, useDefs, useGet, useSend } from '../api';
import { Chart, seriesColor } from '../charts';
import { day, fold, money, moment, num, T } from '../format';
import { Card, Chips, Facts, type FieldSpec, FormPage, Loaded, Page, Search, Select, Stat, Table, useSub } from '../ui';

export function Products() {
  const [q, setQ] = useState('');
  const [type, setType] = useState('');
  const [f, setF] = useState<'aktif' | 'azalan' | 'biten' | 'pasif'>('aktif');
  const types = useDefs('PRODUCT_TYPE');
  const list = useGet<Product[]>('/products');
  const test = { aktif: (p: Product) => p.active, azalan: (p: Product) => p.active && p.low, biten: (p: Product) => p.active && p.stockQty === 0, pasif: (p: Product) => !p.active };
  const base = (list.data ?? []).filter((p) => (!type || String(p.typeId) === type) && fold(`${p.name} ${p.sku}`).includes(fold(q)));
  const rows = base.filter(test[f]);
  return (
    <Page title="Stok" action={<><Link className="btn small" to="/ayarlar/stok">Ayarlar</Link><Link className="btn primary small" to="/stok/yeni">Yeni ürün</Link></>}>
      <div className="stats"><Stat label="Stok değeri" value={money((list.data ?? []).reduce((s, p) => s + p.stockQty * p.avgCost, 0))} hint="Ortalama maliyetle" /><Stat label="Ürün" value={(list.data ?? []).filter(test.aktif).length} /><Stat label="Azalan" value={(list.data ?? []).filter(test.azalan).length} alert={(list.data ?? []).some(test.azalan)} /><Stat label="Biten" value={(list.data ?? []).filter(test.biten).length} /></div>
      <div className="toolbar">
        <Search value={q} onChange={setQ} placeholder="Ürün adı, stok kodu ara" />
        <Select label="Tür" value={type} onChange={setType} options={[{ value: '', label: 'Tüm türler' }, ...types.all.map((d) => ({ value: String(d.id), label: d.name }))]} />
        <Chips value={f} onChange={setF} options={[['aktif', 'Tümü'], ['azalan', 'Azalan', base.filter(test.azalan).length], ['biten', 'Biten', base.filter(test.biten).length], ['pasif', 'Pasif']]} />
      </div>
      <Loaded q={list}>
        {() => <Table rows={rows} rowKey={(p) => p.id} to={(p) => `/stok/${p.id}`} faded={(p) => !p.active} csv="stok" empty={q ? 'Eşleşen ürün yok.' : 'Bu listede ürün yok.'}
          columns={[
            { head: 'Ürün', cell: (p) => p.name, text: (p) => p.name, sort: (p) => p.name }, { head: 'Stok kodu', cell: (p) => p.sku, text: (p) => p.sku, sort: (p) => p.sku }, { head: 'Tür', cell: (p) => types.name(p.typeId), text: (p) => types.name(p.typeId), sort: (p) => types.name(p.typeId) },
            { head: 'Alış ort.', num: true, cell: (p) => money(p.avgCost), text: (p) => p.avgCost, sort: (p) => p.avgCost }, { head: 'Satış', num: true, cell: (p) => money(p.salePrice), text: (p) => p.salePrice, sort: (p) => p.salePrice },
            { head: 'Uyarı sınırı', num: true, cell: (p) => (p.warnAt ? num(p.warnAt) : 'Yok'), text: (p) => p.warnAt }, { head: 'Stok', num: true, cell: (p) => <>{p.low && <span className="badge red">Azaldı</span>} {num(p.stockQty)} {p.unit}</>, text: (p) => p.stockQty, sort: (p) => p.stockQty },
          ]}
          phone={(p) => ({ title: p.name, sub: `${p.sku}, ${money(p.salePrice)}`, right: <>{num(p.stockQty)} {p.unit}{p.low && <span className="badge red">Azaldı</span>}</> })} />}
      </Loaded>
    </Page>
  );
}

export function NewProduct() {
  const navigate = useNavigate();
  return <ProductForm onClose={() => navigate('/stok')} onSaved={(p) => navigate(`/stok/${p.id}`, { replace: true })} />;
}

function ProductForm({ product, onClose, onSaved }: { product?: Product; onClose: () => void; onSaved: (p: Product) => void }) {
  const [types, units] = [useDefs('PRODUCT_TYPE'), useDefs('UNIT')];
  const settings = useGet<Settings>('/settings');
  const send = useSend<Product>('Ürün kaydedildi');
  if (!types.ready || !settings.data) return null;
  const keep = (list: { value: string; label: string }[], value?: string, label?: string) => (value && !list.some((o) => o.value === value) ? [{ value, label: label ?? value }, ...list] : list);
  const fields: FieldSpec[] = [
    { name: 'name', label: 'Ürün adı', required: true, section: 'Ürün' }, { name: 'sku', label: 'Stok kodu', required: true, half: true },
    { name: 'typeId', label: 'Tür', type: 'select', required: true, half: true, options: keep(types.options, product && String(product.typeId), types.name(product?.typeId ?? null)), hint: 'Listeyi Ayarlar, Stok bölümünden düzenlersiniz.' },
    { name: 'unit', label: 'Birim', type: 'select', required: true, half: true, options: keep(units.active.map((d) => ({ value: d.name, label: d.name })), product?.unit) }, { name: 'vatRate', label: 'KDV %', type: 'int', required: true, half: true }, { name: 'salePrice', label: 'Satış fiyatı (KDV hariç)', type: 'number', required: true },
    { name: 'minStock', label: 'Kaç kalınca uyarılsın?', type: 'number', half: true, section: 'Stok uyarısı', hint: `Boş bırakırsanız genel ayar geçerli: ${num(settings.data.lowStockDefault)}. 0 yazarsanız uyarılmaz.` },
    { name: 'maxStock', label: 'Siparişle kaça tamamlansın?', type: 'number', required: true, half: true, hint: 'Sipariş önerisi buna göre hesaplanır.' }, { name: 'active', label: 'Aktif', type: 'check' },
  ];
  return <FormPage title={product ? 'Ürünü düzenle' : 'Yeni ürün'} sub={product?.name} fields={fields} initial={product ?? { vatRate: 20, maxStock: 0, active: true }} busy={send.isPending} onClose={onClose}
    onSubmit={(v) => send.mutate({ path: product ? `/products/${product.id}` : '/products', method: product ? 'PUT' : 'POST', body: { ...v, typeId: Number(v.typeId) } }, { onSuccess: onSaved })} />;
}

export function ProductPage() {
  const { id } = useParams();
  const q = useGet<Product>(`/products/${id}`);
  const moves = useGet<StockMove[]>(`/products/${id}/moves`);
  const types = useDefs('PRODUCT_TYPE');
  const [sub, open] = useSub();
  const send = useSend('Kaydedildi');
  const p = q.data;
  if (!p) return <Page title="Ürün" back="/stok"><Loaded q={q}>{() => null}</Loaded></Page>;
  const close = () => open(null);
  const post = (path: string, body: unknown) => send.mutate({ path: `/products/${p.id}${path}`, body }, { onSuccess: close });
  if (sub === 'duzenle') return <ProductForm product={p} onClose={close} onSaved={close} />;
  if (sub === 'giris') return <FormPage title="Stok girişi" sub={p.name} busy={send.isPending} onClose={close} submit="Stoğa ekle" initial={{ unitCost: p.avgCost || null }} onSubmit={(v) => post('/receive', v)}
    fields={[{ name: 'qty', label: `Miktar (${p.unit})`, type: 'number', required: true, half: true }, { name: 'unitCost', label: 'Birim alış fiyatı (KDV hariç)', type: 'number', required: true, half: true }, { name: 'note', label: 'Kimden, hangi belgeyle?', hint: 'Tedarikçi, irsaliye veya fatura no' }]} />;
  if (sub === 'sayim') return <FormPage title="Sayım düzeltmesi" sub={p.name} busy={send.isPending} onClose={close} initial={{ counted: p.stockQty }} onSubmit={(v) => post('/count', v)} fields={[{ name: 'counted', label: 'Sayılan miktar', type: 'number', required: true }, { name: 'note', label: 'Neden', required: true }]} />;
  const history = [...(moves.data ?? [])].reverse().slice(-30).map((m) => ({ label: day(m.createdAt.slice(0, 10)).replace(/ \d{4}$/, ''), title: `${moment(m.createdAt)}, ${T[m.type]}`, values: { s: m.balanceAfter } }));
  return (
    <Page title={p.name} sub={`${p.sku}, ${types.name(p.typeId)}`} back="/stok" action={<><button className="btn small" onClick={() => open('duzenle')}>Düzenle</button><button className="btn small" onClick={() => open('sayim')}>Sayım</button><button className="btn small primary" onClick={() => open('giris')}>Stok girişi</button></>}>
      <div className="stats"><Stat label="Stok" value={`${num(p.stockQty)} ${p.unit}`} alert={p.low} hint={p.warnAt ? `${num(p.warnAt)} kalınca uyarılır` : 'Uyarı kapalı'} /><Stat label="Satış fiyatı" value={money(p.salePrice)} hint={`KDV %${p.vatRate} hariç`} /><Stat label="Ortalama alış" value={money(p.avgCost)} /><Stat label="Kâr payı" value={p.salePrice > 0 ? `%${num(Math.round(((p.salePrice - p.avgCost) / p.salePrice) * 100))}` : '–'} hint="Satış fiyatına göre" /></div>
      <div className="grid main">
        <Loaded q={moves}>{(r) => <Table rows={r} rowKey={(m) => m.id} csv={`stok-${p.sku}`} empty="Hareket yok."
          columns={[{ head: 'İşlem', cell: (m) => T[m.type], text: (m) => T[m.type], sort: (m) => T[m.type] }, { head: 'Tarih', cell: (m) => moment(m.createdAt), text: (m) => moment(m.createdAt), sort: (m) => m.createdAt }, { head: 'Belge / not', cell: (m) => [m.reference, m.note].filter(Boolean).join(', '), text: (m) => [m.reference, m.note].filter(Boolean).join(', ') }, { head: 'Miktar', num: true, cell: (m) => `${m.qty > 0 ? '+' : ''}${num(m.qty)}`, text: (m) => m.qty, sort: (m) => m.qty }, { head: 'Kalan', num: true, cell: (m) => num(m.balanceAfter), text: (m) => m.balanceAfter }]}
          phone={(m) => ({ title: T[m.type], sub: [moment(m.createdAt), m.reference, m.note].filter(Boolean).join(', '), right: <>{m.qty > 0 && '+'}{num(m.qty)}<small>Kalan {num(m.balanceAfter)}</small></> })} />}</Loaded>
        <div className="stack">{history.length > 1 && <Card title="Stok seyri"><Chart kind="area" height={180} series={[{ key: 's', name: 'Stok', color: seriesColor(0) }]} data={history} /></Card>}<Card title="Değer"><Facts items={[['Stok değeri', money(p.stockQty * p.avgCost)], ['Sipariş hedefi', p.maxStock ? num(p.maxStock) : null]]} /></Card></div>
      </div>
    </Page>
  );
}
