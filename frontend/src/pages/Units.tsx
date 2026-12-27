import { useEffect, useState } from 'react';
import { createPortal } from 'react-dom';
import { useSearchParams } from 'react-router-dom';
import { type ProductOption, useDebounced, useGet, useSend } from '../api';
import { day, dayOf, fold, money, num, parseNumber } from '../format';
import { Barcode, ScanButton } from '../scan';
import { Dropdown } from '../select';
import { Card, ConfirmButton, Loaded, Page, Row, Search } from '../ui';
import { useDepots } from './Depots';
import { useFeature } from './Partials';

interface Use { id: number; unitId: number; code: string; qty: number; kind: 'SALE' | 'TICKET' | 'OTHER'; refId: number | null; refNo: string | null; customerId: number | null; customer: string | null; note: string | null; usedAt: string; usedBy: string | null }
interface Unit { id: number; productId: number; productName: string; code: string; expiresOn: string | null; qty: number; leftQty: number; note: string | null; createdAt: string }
interface ProductUnits { mode: 'SERIAL' | 'LOT' | null; stockQty: number; registered: number; units: Unit[]; uses: Use[] }
interface DocLine { productId: number; name: string; mode: 'SERIAL' | 'LOT'; need: number; used: Use[]; available: Unit[] }

const where = (u: Use) => (u.kind === 'SALE' ? `/satislar/${u.refId}` : u.kind === 'TICKET' ? `/servis/${u.refId}` : undefined);
const soon = (iso: string | null) => !!iso && new Date(iso + 'T00:00').getTime() - Date.now() < 30 * 86400000;

/** Ürün sayfasındaki seri ve parti kutusu: izleme şekli, stoktakiler, yeni kayıt, kime gittiği. Yalnızca "Seri ve parti izleme" özelliği açıkken görünür. */
export function UnitsCard({ productId, unit }: { productId: number; unit: string }) {
  const on = useFeature('seri');
  const q = useGet<ProductUnits>(`/stock-units/product/${productId}`, on);
  const send = useSend('Kaydedildi');
  const [form, setForm] = useState(false);
  const [codes, setCodes] = useState('');
  const [qty, setQty] = useState('');
  const [expires, setExpires] = useState('');
  const [all, setAll] = useState(false);
  if (!on || !q.data) return null;
  const d = q.data;
  const serial = d.mode === 'SERIAL';
  const inStock = d.units.filter((u) => u.leftQty > 0);
  const setMode = (mode: string) => send.mutate({ path: `/stock-units/product/${productId}/mode`, method: 'PUT', body: { mode: mode || null } });
  const add = () => send.mutate({ path: `/stock-units/product/${productId}`, body: serial ? { codes } : { code: codes.trim(), qty: parseNumber(qty), expiresOn: expires || null } }, { onSuccess: () => { setForm(false); setCodes(''); setQty(''); setExpires(''); } });
  return (
    <Card title={serial ? 'Seri numaraları' : d.mode === 'LOT' ? 'Partiler' : 'Seri ve parti'} sub={d.mode ? `Stokta ${num(d.stockQty)} ${unit}, kayıtlı ${num(d.registered)}${d.registered !== d.stockQty ? ' (eşit değil)' : ''}` : 'Bu ürün numarasıyla izlenmiyor'}
      action={d.mode && !form && <button className="btn small" onClick={() => setForm(true)}>{serial ? 'Seri ekle' : 'Parti ekle'}</button>}>
      <div className="field pad"><label htmlFor="izleme">Nasıl izlensin?</label><Dropdown id="izleme" label="İzleme şekli" value={d.mode ?? ''} onChange={(v) => setMode(String(v))}
        options={[{ id: '', label: 'İzlenmez' }, { id: 'SERIAL', label: 'Seri numarasıyla (her biri tek adet)' }, { id: 'LOT', label: 'Parti numarası ve son kullanma tarihiyle' }]} /></div>
      {form && <div className="pad stack">
        {serial ? <div className="field"><label htmlFor="seriler">Seri numaraları</label><textarea id="seriler" rows={4} value={codes} placeholder="Her satıra bir seri numarası" onChange={(e) => setCodes(e.target.value)} />
          <ScanButton keep label="Kamerayla okut" onCode={(c) => setCodes((x) => (x.split(/\r?\n/).includes(c) ? x : `${x}${x && !x.endsWith('\n') ? '\n' : ''}${c}\n`))} /></div>
          : <><div className="field"><label htmlFor="parti">Parti numarası</label><input id="parti" value={codes} maxLength={80} onChange={(e) => setCodes(e.target.value)} /></div>
            <div className="buy-values"><div className="field"><label htmlFor="parti-adet">Adet ({unit})</label><input id="parti-adet" inputMode="decimal" value={qty} onChange={(e) => setQty(e.target.value)} /></div>
              <div className="field"><label htmlFor="parti-skt">Son kullanma tarihi</label><input id="parti-skt" type="date" value={expires} onChange={(e) => setExpires(e.target.value)} /></div></div></>}
        <div className="actions"><button className="btn" onClick={() => setForm(false)}>Vazgeç</button><button className="btn primary" disabled={!codes.trim() || (!serial && !parseNumber(qty)) || send.isPending} onClick={add}>Kaydet</button></div>
      </div>}
      {d.mode && (all ? d.units : inStock).slice(0, all ? 300 : 30).map((u) => (
        <Row key={u.id} faded={u.leftQty <= 0} title={u.code} sub={[u.expiresOn && `SKT ${day(u.expiresOn)}`, u.leftQty <= 0 && d.uses.filter((x) => x.unitId === u.id).map((x) => x.customer ?? x.note ?? x.refNo).filter(Boolean).join(', ')].filter(Boolean).join(', ')}
          right={<>{!serial && <span className={soon(u.expiresOn) && u.leftQty > 0 ? 'neg' : undefined}>{num(u.leftQty)} / {num(u.qty)}</span>}{serial && u.leftQty <= 0 && <span className="badge gray">Çıktı</span>}
            {u.leftQty === u.qty && <ConfirmButton className="btn small quiet" label="Sil" confirm="Sil" question={`${u.code} kaydı silinsin mi?`} onConfirm={() => send.mutate({ path: `/stock-units/${u.id}`, method: 'DELETE' })} />}</>} />))}
      {d.mode && !inStock.length && !all && <p className="muted">Stokta kayıtlı {serial ? 'seri numarası' : 'parti'} yok.</p>}
      {d.mode && d.units.length > inStock.length && <div className="actions"><button className="btn small quiet" data-view onClick={() => setAll(!all)}>{all ? 'Yalnız stoktakiler' : `Çıkanları da göster (${d.units.length - inStock.length})`}</button></div>}
    </Card>
  );
}

/** Satış ya da servis kaydındaki izlenen ürünler: hangi seri ya da parti verildi. Belgede izlenen ürün yoksa kutu çıkmaz. */
export function DocUnitsCard({ kind, refId, active }: { kind: 'SALE' | 'TICKET'; refId: number; active: boolean }) {
  const on = useFeature('seri');
  const q = useGet<DocLine[]>(`/unit-uses/doc?kind=${kind}&refId=${refId}`, on && active);
  const send = useSend('Kaydedildi');
  const [qty, setQty] = useState<Record<number, string>>({});
  if (!on || !active || !q.data?.length) return null;
  return (
    <Card title="Seri ve parti" sub="Verilen ürünün hangi seri ya da partiden çıktığı; müşterinin geçmişinde ve seri sorgusunda görünür">
      {q.data.map((l) => {
        const given = l.used.reduce((n, u) => n + u.qty, 0);
        return (
          <div className="buy-line" key={l.productId}>
            <b>{l.name} <small className={given < l.need ? 'neg' : 'muted'}>{num(given)} / {num(l.need)} seçildi</small></b>
            {l.used.map((u) => <Row key={u.id} title={u.code} sub={l.mode === 'LOT' ? `${num(u.qty)} adet` : undefined} right={<button className="btn small quiet" disabled={send.isPending} onClick={() => send.mutate({ path: `/unit-uses/${u.id}`, method: 'DELETE' })}>Çıkar</button>} />)}
            {given < l.need && (l.available.length ? <div className="buy-values">
              {l.mode === 'LOT' && <div className="field"><label htmlFor={`uq${l.productId}`}>Adet</label><input id={`uq${l.productId}`} inputMode="decimal" value={qty[l.productId] ?? String(l.need - given).replace('.', ',')} onChange={(e) => setQty({ ...qty, [l.productId]: e.target.value })} /></div>}
              <div className="field"><label htmlFor={`uu${l.productId}`}>{l.mode === 'SERIAL' ? 'Seri numarası seç' : 'Parti seç'}</label><Dropdown id={`uu${l.productId}`} label={l.mode === 'SERIAL' ? 'Seri numarası' : 'Parti'} value={null}
                options={l.available.map((u) => ({ id: u.id, label: u.code, hint: l.mode === 'LOT' ? `${num(u.leftQty)} kaldı${u.expiresOn ? `, SKT ${day(u.expiresOn)}` : ''}` : undefined }))}
                onChange={(v) => send.mutate({ path: '/unit-uses', body: { unitId: v, kind, refId, qty: l.mode === 'LOT' ? parseNumber(qty[l.productId] ?? String(l.need - given)) : 1 } })} /></div>
            </div> : <p className="muted">Stokta kayıtlı {l.mode === 'SERIAL' ? 'seri numarası' : 'parti'} yok. Ürünün sayfasından ekleyin.</p>)}
          </div>
        );
      })}
    </Card>
  );
}

/** Seri ve parti sorgusu: numaradan ürünü, stokta olup olmadığını ve kime gittiğini bulur; son kullanma tarihi yaklaşan partileri listeler. */
export function UnitFind() {
  const [params, setParams] = useSearchParams();
  const [text, setText] = useState(params.get('no') ?? '');
  const needle = useDebounced(text.trim());
  const found = useGet<{ unit: Unit; uses: Use[] }[]>(`/unit-uses/find?q=${encodeURIComponent(needle)}`, needle.length >= 2);
  const expiring = useGet<Unit[]>('/stock-units/expiring?days=30');
  useEffect(() => { setParams(needle ? { no: needle } : {}, { replace: true }); }, [needle, setParams]);
  return (
    <Page title="Seri ve parti" action={<ScanButton onCode={setText} />} narrow>
      <Card title="Numaradan bul" sub="Seri ya da parti numarasını yazın ya da okutun">
        <div className="pad"><Search value={text} onChange={setText} placeholder="Seri ya da parti numarası" /></div>
        {needle.length >= 2 && <Loaded q={found}>{(rows) => <>{rows.map(({ unit: u, uses }) => (
          <div className="buy-line" key={u.id}>
            <Row to={`/stok/${u.productId}`} title={`${u.code}, ${u.productName}`} sub={[`Kayıt ${dayOf(u.createdAt)}`, u.expiresOn && `SKT ${day(u.expiresOn)}`].filter(Boolean).join(', ')}
              right={<span className={`badge ${u.leftQty > 0 ? 'green' : 'gray'}`}>{u.leftQty > 0 ? `Stokta${u.qty > 1 ? ` ${num(u.leftQty)}` : ''}` : 'Çıktı'}</span>} />
            {uses.map((x) => <Row key={x.id} to={where(x)} title={x.customer ?? x.note ?? 'Çıkış'} sub={[x.refNo, dayOf(x.usedAt), x.qty !== 1 && `${num(x.qty)} adet`, x.usedBy].filter(Boolean).join(', ')} right={where(x) ? '›' : undefined} />)}
          </div>))}
          {!rows.length && <p className="muted">Bu numarayla kayıt yok.</p>}</>}</Loaded>}
      </Card>
      {(expiring.data?.length ?? 0) > 0 && <Card title="Son kullanma tarihi yaklaşan partiler" sub="30 gün içinde dolacak ya da dolmuş, stokta kalanlar">
        {expiring.data!.map((u) => <Row key={u.id} to={`/stok/${u.productId}`} title={`${u.productName}, ${u.code}`} sub={`SKT ${day(u.expiresOn)}`} right={<span className={new Date(u.expiresOn + 'T00:00') < new Date() ? 'neg' : undefined}>{num(u.leftQty)}</span>} />)}
      </Card>}
    </Page>
  );
}

interface CountRow { productId: number; label: string; unit: string; counted: string }

/** Barkodla sayım: okutulan her barkod o ürünü bir artırır; bitince sayılan miktarlar stoğa işlenir. Okuyucu (klavye gibi yazar) ya da telefon kamerası kullanılır. */
export function StockCount() {
  const products = useGet<ProductOption[]>('/lookup/products');
  const depots = useDepots();
  const [depot, setDepot] = useState<number | null>(null);
  const [rows, setRows] = useState<CountRow[]>([]);
  const [text, setText] = useState('');
  const [miss, setMiss] = useState('');
  const [note, setNote] = useState('Barkodla sayım');
  const [done, setDone] = useState<number | null>(null);
  const [busy, setBusy] = useState(false);
  const send = useSend();
  const add = (code: string) => {
    const c = fold(code.trim());
    if (!c) return;
    const p = (products.data ?? []).find((x) => x.tracked && fold(x.label.split(' · ')[0]) === c);
    if (!p) { setMiss(code.trim()); return; }
    setMiss('');
    setRows((r) => (r.some((x) => x.productId === p.id) ? r.map((x) => (x.productId === p.id ? { ...x, counted: String((parseNumber(x.counted) ?? 0) + 1).replace('.', ',') } : x))
      : [{ productId: p.id, label: p.label, unit: p.unit, counted: '1' }, ...r]));
  };
  const valid = rows.length > 0 && rows.every((r) => parseNumber(r.counted) != null) && !!note.trim() && (!depots.length || !!depot);
  const apply = async () => {
    setBusy(true);
    let ok = 0;
    for (const r of rows) {
      const counted = parseNumber(r.counted);
      try {
        await send.mutateAsync(depot ? { path: '/depots/count', body: { productId: r.productId, warehouseId: depot, counted, note } } : { path: `/products/${r.productId}/count`, body: { counted, note } });
        ok++;
      } catch { break; }
    }
    setBusy(false);
    if (ok === rows.length) { setDone(ok); setRows([]); } else setRows((x) => x.slice(ok));
  };
  return (
    <Page title="Barkodla sayım" back="/stok" narrow>
      {done != null && <Card><p className="pad">{done} ürünün sayımı stoğa işlendi.</p></Card>}
      <Card title="Okut" sub="Barkodu okutun ya da stok kodunu yazıp Enter'a basın; her okutma bir adet sayar">
        {depots.length > 0 && <div className="field pad"><label htmlFor="sayim-depo">Hangi depo sayılıyor? *</label><Dropdown id="sayim-depo" label="Depo" value={depot} onChange={(v) => setDepot(Number(v))} options={depots.map((d) => ({ id: d.id, label: d.branchName ? `${d.branchName}, ${d.name}` : d.name }))} /></div>}
        <div className="field pad"><input autoFocus aria-label="Barkod ya da stok kodu" value={text} placeholder="Barkod ya da stok kodu" onChange={(e) => setText(e.target.value)} onKeyDown={(e) => { if (e.key === 'Enter') { add(text); setText(''); } }} /></div>
        <div className="actions"><ScanButton keep className="btn" label="Kamerayla okut" onCode={add} /></div>
        {miss && <p className="form-error pad">"{miss}" stok kodlu, stoğu tutulan bir ürün yok.</p>}
      </Card>
      <Card title="Sayılanlar" sub={rows.length ? `${rows.length} ürün` : undefined}>
        {rows.map((r) => <div className="count-row" key={r.productId}><span>{r.label}</span><input aria-label={`${r.label} sayılan`} inputMode="decimal" value={r.counted} onChange={(e) => setRows((x) => x.map((y) => (y.productId === r.productId ? { ...y, counted: e.target.value } : y)))} /><small>{r.unit}</small>
          <button className="btn small quiet" onClick={() => setRows((x) => x.filter((y) => y.productId !== r.productId))}>Çıkar</button></div>)}
        {!rows.length && <p className="muted">Henüz ürün okutulmadı. Yalnızca okutulan ürünlerin stoğu sayılan miktara eşitlenir; okutulmayan ürünlere dokunulmaz.</p>}
        {rows.length > 0 && <div className="field pad"><label htmlFor="sayim-not">Neden *</label><input id="sayim-not" value={note} maxLength={500} onChange={(e) => setNote(e.target.value)} /></div>}
      </Card>
      <div className="dock"><button className="btn primary" disabled={!valid || busy} onClick={apply}>{busy ? 'İşleniyor…' : `Sayımı stoğa işle (${rows.length})`}</button></div>
    </Page>
  );
}

/** Barkodlu etiket: ürünün adı, fiyatı ve stok kodunun barkodu; istenen adette yazdırılır. */
export function LabelButton({ name, sku, price, vatRate }: { name: string; sku: string; price: number; vatRate: number }) {
  const [open, setOpen] = useState(false);
  const [count, setCount] = useState('1');
  const [withPrice, setWithPrice] = useState(true);
  useEffect(() => {
    if (!open) return;
    document.body.classList.add('has-doc');
    return () => document.body.classList.remove('has-doc');
  }, [open]);
  const n = Math.min(200, Math.max(1, Math.round(parseNumber(count) ?? 1)));
  return <><button type="button" data-view className="btn small" onClick={() => setOpen(true)}>Etiket</button>
    {open && createPortal(
      <div className="doc-layer" role="dialog" aria-modal="true" aria-label="Etiket yazdır" onPointerDown={(e) => { if (e.target === e.currentTarget) setOpen(false); }}>
        <div className="doc-bar">
          <span className="inline"><label htmlFor="etiket-adet">Adet</label><input id="etiket-adet" inputMode="numeric" style={{ width: 70 }} value={count} onChange={(e) => setCount(e.target.value)} />
            <label className="check"><input type="checkbox" checked={withPrice} onChange={(e) => setWithPrice(e.target.checked)} /><span>Fiyat yazılsın (KDV dahil)</span></label></span>
          <span className="doc-bar-right"><button type="button" data-view className="btn small" onClick={() => setOpen(false)}>Kapat</button><button type="button" data-view className="btn small primary" onClick={() => window.print()}>Yazdır</button></span>
        </div>
        <div className="labels">{Array.from({ length: n }, (_, i) => <div className="label" key={i}><b>{name}</b>{withPrice && <strong>{money(Math.round(price * (100 + vatRate)) / 100)}</strong>}<Barcode value={sku} /><small>{sku}</small></div>)}</div>
      </div>, document.body)}</>;
}
