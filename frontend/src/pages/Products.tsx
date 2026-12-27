import { useState } from 'react';
import { FilterBox, groupBy } from '../filter';
import { Link, useNavigate, useParams } from 'react-router-dom';
import { ScanButton } from '../scan';
import { SupplyCard } from './Orders';
import { DepotCard } from './Depots';
import { LabelButton, UnitsCard } from './Units';
import { can, canWrite, type Device, type Me, type Product, type Settings, type StockMove, useDebounced, useDefs, useGet, usePage, useSend, useVatRates, useMay } from '../api';
import { Chart, seriesColor } from '../charts';
import { money, moment, num, T, dayOf } from '../format';
import { Card, type Column, Facts, type FieldSpec, FormPage, Loaded, Page, Row, Stat, Table, useSort, useSub } from '../ui';
import { ShelfCard } from './Partials';

/** Stok takibi (Stok modülü) açık mı? Kapalıysa ürün listesi yalnızca ad, fiyat ve KDV'dir: miktar, maliyet, sayım ve giriş gösterilmez. */
/** Sütun listesini türünü bozmadan süzer. */
const only = (list: Column<Product>[], keep: (x: Column<Product>) => boolean) => list.filter(keep);
const useStok = () => useGet<Me>('/auth/me').data?.modules.includes('stok') !== false;

/** Ürünler: arama, süzgeç ve sıralama sunucuda yapılır, kayıtlar sayfa sayfa gelir; stok değeri ve azalan sayısı sunucuda hesaplanır. */
export function Products() {
  const [q, setQ] = useState(() => new URLSearchParams(window.location.search).get('q') ?? ''); // adresteki arama: soruyla sor kutusu listeyi aranmış açar
  const [by, setBy] = useState('');
  const [type, setType] = useState('');
  const [f, setF] = useState<'aktif' | 'azalan' | 'biten' | 'pasif'>('aktif');
  const types = useDefs('PRODUCT_TYPE');
  const sorting = useSort();
  const stok = useStok();
  const cost = useMay('stok.maliyet');
  const page = usePage<Product, { stats: { value: number; active: number; low: number; out: number }; counts: { azalan: number; biten: number }; groups?: Record<string, number> }>('/products/page', { q: useDebounced(q), f, type, group: by, ...sorting.params });
  const st = page.facets?.stats;
  return (
    <Page title={stok ? 'Stok' : 'Ürünler ve hizmetler'} action={<><Link className="btn primary small" to="/stok/yeni">{stok ? 'Yeni ürün' : 'Yeni ürün ya da hizmet'}</Link><ScanButton onCode={setQ} /></>}>
      <div className="stats" hidden={!stok}>{cost && <Stat label="Stok değeri" value={money(st?.value ?? 0)} hint="Ortalama maliyetle" />}<Stat label="Ürün" value={st?.active ?? 0} /><Stat label="Azalan" value={st?.low ?? 0} alert={(st?.low ?? 0) > 0} /><Stat label="Biten" value={st?.out ?? 0} /></div>
      <FilterBox q={q} onQ={setQ} placeholder="Ürün adı, stok kodu ara" groups={[{ label: 'Stok', value: f, onChange: setF, options: [['aktif', 'Tümü'], ['azalan', 'Azalan', page.facets?.counts.azalan], ['biten', 'Biten', page.facets?.counts.biten], ['pasif', 'Pasif']] }, { label: 'Tür', value: type, onChange: setType, options: [['', 'Tüm türler'], ...types.all.map((d): [string, string] => [String(d.id), d.name])] }, groupBy(by, setBy, [['tur', 'Türe göre']])]} />
      <Loaded q={page.q}>
        {() => <Table rows={page.rows} rowKey={(p) => p.id} to={(p) => `/stok/${p.id}`} faded={(p) => !p.active} csv="stok" group={!by ? undefined : (p) => types.all.find((d) => d.id === p.typeId)?.name ?? 'Türsüz'} empty={q ? 'Eşleşen ürün yok.' : 'Bu listede ürün yok.'}
          paged={{ ...page, sort: sorting.sort, onSort: sorting.setSort, groupCount: by ? (p) => page.facets?.groups?.[String(p.typeId ?? '')] : undefined }}
          columns={only([
            { head: 'Ürün', cell: (p) => p.name, text: (p) => p.name, sortKey: 'name' }, { head: 'Stok kodu', cell: (p) => p.sku, text: (p) => p.sku, sortKey: 'sku' }, { head: 'Tür', cell: (p) => types.name(p.typeId), text: (p) => types.name(p.typeId), sortKey: 'type' },
            ...(cost ? [{ head: 'Alış ort.', num: true, cell: (p: Product) => money(p.avgCost), text: (p: Product) => p.avgCost, sortKey: 'cost' }] : []), { head: 'Satış', num: true, cell: (p) => money(p.salePrice), text: (p) => p.salePrice, sortKey: 'price' },
            { head: 'Uyarı sınırı', num: true, cell: (p) => (p.warnAt ? num(p.warnAt) : 'Yok'), text: (p) => p.warnAt }, { head: 'Stok', num: true, cell: (p) => (!p.tracked ? <span className="badge gray">Hizmet</span> : <>{p.low && <span className="badge red">Azaldı</span>} {num(p.hereQty ?? p.stockQty)} {p.unit}{p.hereQty != null && p.hereQty !== p.stockQty && <small>Toplam {num(p.stockQty)}</small>}</>), text: (p) => (p.tracked ? p.stockQty : ''), sortKey: 'stock' },
          ], (c) => stok || !['Alış ort.', 'Uyarı sınırı', 'Stok'].includes(String(c.head)))}
          phone={(p) => ({ title: p.name, sub: `${p.sku}, ${money(p.salePrice)}`, right: !stok ? money(p.salePrice) : !p.tracked ? <span className="badge gray">Hizmet</span> : <>{num(p.hereQty ?? p.stockQty)} {p.unit}{p.low && <span className="badge red">Azaldı</span>}</> })} />}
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
  const rates = useVatRates(product?.vatRate);
  const stok = useStok();
  if (!types.ready || !settings.data) return null;
  const keep = (list: { value: string; label: string }[], value?: string, label?: string) => (value && !list.some((o) => o.value === value) ? [{ value, label: label ?? value }, ...list] : list);
  const fields: FieldSpec[] = [
    { name: 'name', label: 'Ürün adı', required: true, section: 'Ürün' }, { name: 'sku', label: 'Stok kodu', required: true, half: true },
    { name: 'typeId', label: 'Tür', type: 'select', required: true, half: true, options: keep(types.options, product && String(product.typeId), types.name(product?.typeId ?? null)), hint: 'Listeyi Ayarlar, Stok bölümünden düzenlersiniz.' },
    { name: 'unit', label: 'Birim', type: 'select', required: true, half: true, options: keep(units.active.map((d) => ({ value: d.name, label: d.name })), product?.unit) }, { name: 'vatRate', label: 'KDV oranı', type: 'select', required: true, half: true, options: rates, hint: 'Oran listesi Ayarlar, Satış bölümündedir.' }, { name: 'salePrice', label: 'Satış fiyatı (KDV hariç)', type: 'number', required: true },
    { name: 'tracked', label: 'Stoğu tutulur', type: 'check', show: () => stok, hint: 'İşçilik, kurulum, danışmanlık gibi hizmetlerde kapatın: satılır ve alınır ama miktarı izlenmez, stoktan düşmez.' },
    { name: 'minStock', label: 'Kaç kalınca uyarılsın?', type: 'number', half: true, section: 'Stok uyarısı', show: (v) => stok && v.tracked !== false, hint: `Boş bırakırsanız genel ayar geçerli: ${num(settings.data.lowStockDefault)}. 0 yazarsanız uyarılmaz.` },
    { name: 'maxStock', label: 'Siparişle kaça tamamlansın?', type: 'number', required: true, half: true, show: (v) => stok && v.tracked !== false, hint: 'Sipariş önerisi buna göre hesaplanır.' }, { name: 'accountingCode', label: 'Muhasebe programındaki stok kodu', hint: 'Logo gibi programlara aktarım için. Kullanmıyorsanız boş bırakın.' }, { name: 'active', label: 'Aktif', type: 'check' },
  ];
  return <FormPage title={product ? 'Ürünü düzenle' : 'Yeni ürün'} sub={product?.name} fields={fields} initial={product ?? { vatRate: 20, maxStock: 0, active: true, tracked: true }} busy={send.isPending} onClose={onClose}
    onSubmit={(v) => send.mutate({ path: product ? `/products/${product.id}` : '/products', method: product ? 'PUT' : 'POST', body: { ...v, typeId: Number(v.typeId), vatRate: Number(v.vatRate), maxStock: v.maxStock ?? 0 } }, { onSuccess: onSaved })} />;
}

export function ProductPage() {
  const { id } = useParams();
  const q = useGet<Product>(`/products/${id}`);
  const stok = useStok();
  const moves = useGet<StockMove[]>(`/products/${id}/moves`);
  // Birden fazla şube varsa ürünün şubelere dağılımı ve transfer görünür
  const split = useGet<{ branchId: number; name: string; qty: number }[]>(`/products/${id}/branches`).data ?? [];
  const types = useDefs('PRODUCT_TYPE');
  // Teknik servis modülü açıksa bu üründen kiraya verilmiş cihazlar görünür
  const servis = !!useGet<Me>('/auth/me').data?.modules.includes('servis');
  const devices = useMay('servis.hepsi');
  const rented = usePage<Device>('/devices/page', { productId: id, where: 'RENTED' }, { size: 200, enabled: servis && devices }).rows;
  const mayMove = useMay('stok.hareket'), cost = useMay('stok.maliyet');
  const me = useGet<Me>('/auth/me').data;
  const buys = !!me && me.modules.includes('satinalma') && can(me, 'satinalma'), buysWrite = !!me && canWrite(me, 'satinalma');
  const [sub, open] = useSub();
  const send = useSend('Kaydedildi');
  const p = q.data;
  if (!p) return <Page title="Ürün" back="/stok"><Loaded q={q}>{() => null}</Loaded></Page>;
  const close = () => open(null);
  const post = (path: string, body: unknown) => send.mutate({ path: `/products/${p.id}${path}`, body }, { onSuccess: close });
  if (sub === 'duzenle') return <ProductForm product={p} onClose={close} onSaved={close} />;
  if (sub === 'giris') return <FormPage title="Stok girişi" sub={p.name} busy={send.isPending} onClose={close} submit="Stoğa ekle" initial={{ unitCost: p.avgCost || null }} onSubmit={(v) => post('/receive', v)}
    fields={[{ name: 'qty', label: `Miktar (${p.unit})`, type: 'number', required: true, half: true }, { name: 'unitCost', label: 'Birim alış fiyatı (KDV hariç)', type: 'number', required: true, half: true }, { name: 'note', label: 'Kimden, hangi belgeyle?', hint: 'Tedarikçi, irsaliye veya fatura no' }]} />;
  if (sub === 'transfer') return <FormPage title="Şubeler arası transfer" sub={p.name} busy={send.isPending} onClose={close} submit="Transfer et" initial={{ fromBranchId: split.find((b) => b.qty > 0)?.branchId, toBranchId: split.find((b) => b.qty <= 0)?.branchId ?? split[1]?.branchId }}
    onSubmit={(v) => post('/transfer', { ...v, fromBranchId: Number(v.fromBranchId), toBranchId: Number(v.toBranchId) })}
    fields={[{ name: 'fromBranchId', label: 'Gönderen şube', type: 'select', half: true, options: split.map((b) => ({ value: String(b.branchId), label: `${b.name} (${num(b.qty)} ${p.unit})` })) }, { name: 'toBranchId', label: 'Alan şube', type: 'select', half: true, options: split.map((b) => ({ value: String(b.branchId), label: b.name })) },
      { name: 'qty', label: `Miktar (${p.unit})`, type: 'number', required: true, half: true }, { name: 'note', label: 'Not' }]} />;
  if (sub === 'sayim') return <FormPage title="Sayım düzeltmesi" sub={p.name} busy={send.isPending} onClose={close} initial={{ counted: p.stockQty }} onSubmit={(v) => post('/count', v)} fields={[{ name: 'counted', label: 'Sayılan miktar', type: 'number', required: true }, { name: 'note', label: 'Neden', required: true }]} />;
  const history = [...(moves.data ?? [])].reverse().slice(-30).map((m) => ({ label: dayOf(m.createdAt).replace(/ \d{4}$/, ''), title: `${moment(m.createdAt)}, ${T[m.type]}`, values: { s: m.balanceAfter } }));
  return (
    <Page title={p.name} sub={`${p.sku}, ${types.name(p.typeId)}`} back="/stok" action={<><button className="btn small" onClick={() => open('duzenle')}>Düzenle</button><LabelButton name={p.name} sku={p.sku} price={p.salePrice} vatRate={p.vatRate} />{p.tracked && stok && mayMove && <><button className="btn small" onClick={() => open('sayim')}>Sayım</button><button className="btn small primary" onClick={() => open('giris')}>Stok girişi</button></>}</>}>
      <div className="stats">{p.tracked && stok ? <Stat label="Stok" value={`${num(p.stockQty)} ${p.unit}`} alert={p.low} hint={p.warnAt ? `${num(p.warnAt)} kalınca uyarılır` : 'Uyarı kapalı'} /> : <Stat label="Stok" value="Tutulmuyor" hint={stok ? 'Hizmet: miktarı izlenmez' : 'Stok takibi kapalı'} />}<Stat label="Satış fiyatı" value={money(p.salePrice)} hint={`KDV %${p.vatRate} hariç`} />{cost && <><Stat label="Ortalama alış" value={money(p.avgCost)} /><Stat label="Kâr payı" value={p.salePrice > 0 ? `%${num(Math.round(((p.salePrice - p.avgCost) / p.salePrice) * 100))}` : '–'} hint="Satış fiyatına göre" /></>}</div>
      <div className="grid main">
        <Loaded q={moves}>{(r) => <Table rows={r} rowKey={(m) => m.id} csv={`stok-${p.sku}`} empty="Hareket yok."
          columns={[{ head: 'İşlem', cell: (m) => T[m.type], text: (m) => T[m.type], sort: (m) => T[m.type] }, { head: 'Tarih', cell: (m) => moment(m.createdAt), text: (m) => moment(m.createdAt), sort: (m) => m.createdAt }, { head: 'Belge / not', cell: (m) => [m.reference, m.note].filter(Boolean).join(', '), text: (m) => [m.reference, m.note].filter(Boolean).join(', ') }, { head: 'Miktar', num: true, cell: (m) => `${m.qty > 0 ? '+' : ''}${num(m.qty)}`, text: (m) => m.qty, sort: (m) => m.qty }, { head: 'Kalan', num: true, cell: (m) => num(m.balanceAfter), text: (m) => m.balanceAfter }]}
          phone={(m) => ({ title: T[m.type], sub: [moment(m.createdAt), m.reference, m.note].filter(Boolean).join(', '), right: <>{m.qty > 0 && '+'}{num(m.qty)}<small>Kalan {num(m.balanceAfter)}</small></> })} />}</Loaded>
        <div className="stack"><ShelfCard productId={p.id} />{p.tracked && stok && <DepotCard productId={p.id} unit={p.unit} />}{p.tracked && stok && <UnitsCard productId={p.id} unit={p.unit} />}{buys && p.tracked && <SupplyCard productId={p.id} canWrite={buysWrite} />}{rented.length > 0 && <Card title="Kirada olanlar" sub={`${rented.length} adet müşteride; stok sayısına dahil değil, mülkiyeti bizde`}>{rented.map((d) => <Row key={d.id} to={`/cihazlar/${d.id}`} title={d.customerTitle} sub={`${d.brand} ${d.model}, ${d.serialNo}`} right="›" />)}</Card>}{split.length > 1 && <Card title="Şubelere göre stok" sub="Giriş, çıkış ve sayım seçili şubeye işlenir" action={mayMove && <button className="btn small" onClick={() => open('transfer')}>Transfer</button>}>{split.map((b) => <Row key={b.branchId} title={b.name} right={`${num(b.qty)} ${p.unit}`} />)}</Card>}{history.length > 1 && <Card title="Stok seyri"><Chart kind="area" height={180} series={[{ key: 's', name: 'Stok', color: seriesColor(0) }]} data={history} /></Card>}<Card title="Değer"><Facts items={[['Stok değeri', cost ? money(p.stockQty * p.avgCost) : null], ['Sipariş hedefi', p.maxStock ? num(p.maxStock) : null]]} /></Card></div>
      </div>
    </Page>
  );
}
