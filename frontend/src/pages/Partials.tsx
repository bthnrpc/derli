import { type ReactNode, useState } from 'react';
import { Link, useNavigate, useParams } from 'react-router-dom';
import { type Customer, type Me, useGet, useSend, useMay } from '../api';
import { PrintButton } from '../doc';
import { day, money, num, parseNumber, today } from '../format';
import { Dropdown } from '../select';
import { Card, Chips, ConfirmButton, FormPage, Loaded, Page, Row } from '../ui';

/** Uygulama içi özellik açık mı (fiyat listesi, sevk irsaliyesi gibi). */
export const useFeature = (key: string) => !!useGet<Me>('/auth/me').data?.features?.includes(key);

interface PickLine { id: number; label: string; max: number; unit: string; hint?: string }

/**
 * Bir belgenin satırlarından kısmi adet seçme sayfası: iade faturası, tedarikçiye iade ve sevk irsaliyesi aynı kalıbı kullanır.
 * Her satırda en çok kalan adet kadar yazılır; boş bırakılan satır alınmaz.
 */
function LineQtyPage({ title, sub, back, lines, submit, busy, children, priceLabel, top, onSubmit }: {
  title: string; sub?: string; back: string; lines: PickLine[]; submit: string; busy: boolean; children?: ReactNode; top?: ReactNode;
  /** Verilirse her satırda adedin yanında tutar da sorulur (fiyat farkı). */
  priceLabel?: string; onSubmit: (picked: { lineId: number; qty: number; price: number | null }[]) => void;
}) {
  const navigate = useNavigate();
  const [qty, setQty] = useState<Record<number, string>>({});
  const [price, setPrice] = useState<Record<number, string>>({});
  const picked = lines.map((l) => ({ lineId: l.id, qty: parseNumber(qty[l.id] ?? '') ?? 0, max: l.max, price: priceLabel ? parseNumber(price[l.id] ?? '') : null })).filter((x) => x.qty > 0);
  const valid = picked.length > 0 && picked.every((x) => x.qty <= x.max + 1e-9 && (!priceLabel || (x.price ?? 0) > 0));
  const open = lines.filter((l) => l.max > 0);
  return (
    <Page title={title} sub={sub} onBack={() => navigate(back)} narrow>
      {top}
      <Card title="Kalemler" action={open.length > 0 && <button className="btn small" onClick={() => setQty(Object.fromEntries(open.map((l) => [l.id, String(l.max).replace('.', ',')])))}>Hepsini al</button>}>
        {open.map((l) => (
          <div className="buy-line" key={l.id}>
            <div className="buy-values">
              <div className="field" style={{ gridColumn: 'span 2' }}><span className="label">{l.label}</span><small>En çok {num(l.max)} {l.unit}{l.hint ? `, ${l.hint}` : ''}</small></div>
              <div className="field"><label htmlFor={`q${l.id}`}>Adet</label><input id={`q${l.id}`} inputMode="decimal" value={qty[l.id] ?? ''} onChange={(e) => setQty({ ...qty, [l.id]: e.target.value })} /></div>
              {priceLabel && <div className="field"><label htmlFor={`f${l.id}`}>{priceLabel}</label><input id={`f${l.id}`} inputMode="decimal" value={price[l.id] ?? ''} onChange={(e) => setPrice({ ...price, [l.id]: e.target.value })} /></div>}
            </div>
          </div>
        ))}
        {!open.length && <p className="muted">Alınabilecek kalem kalmadı.</p>}
      </Card>
      {children}
      <div className="dock"><button className="btn primary" disabled={!valid || busy} onClick={() => onSubmit(picked.map(({ lineId, qty, price }) => ({ lineId, qty, price })))}>{busy ? 'Kaydediliyor…' : submit}</button></div>
    </Page>
  );
}

// ---- İade faturası

interface ReturnView { lines: { lineId: number; description: string; qty: number; unit: string; unitPrice: number; vatRate: number; left: number }[];
  returns: { id: number; no: string; date: string; reason: string | null; restock: boolean; total: number; status: 'ISSUED' | 'CANCELLED'; createdBy: string }[] }

/** Fatura sayfasındaki iadeler kartı: yazılmış iadeler ve yeni iade bağlantısı. Yalnızca kesilmiş faturada görünür. */
export function InvoiceReturnsCard({ invoiceId, issued }: { invoiceId: number; issued: boolean }) {
  const q = useGet<ReturnView>(`/invoices/${invoiceId}/returns`, issued);
  const send = useSend('İade iptal edildi');
  const allowed = useMay('satis.iade');
  if (!issued) return null;
  const can = allowed && (q.data?.lines ?? []).some((l) => l.left > 0);
  return (
    <Card title="İade ve fiyat farkı" sub="Faturanın bir kısmı ya da tamamı geri alınır; müşterinin borcu düşer" action={can && <Link className="btn small" to={`/faturalar/${invoiceId}/iade`}>İade yaz</Link>}>
      {(q.data?.returns ?? []).map((r) => <Row key={r.id} faded={r.status === 'CANCELLED'} title={`${r.no}, ${money(r.total)}`} sub={[day(r.date), r.reason, r.restock && 'ürünler stoğa döndü', r.status === 'CANCELLED' && 'iptal edildi'].filter(Boolean).join(' · ')}
        right={allowed && r.status === 'ISSUED' && <ConfirmButton className="btn small" label="İptal et" confirm="İptal et" disabled={send.isPending} question={`${r.no} iptal edilecek: müşterinin borcu geri yazılır, stoğa dönen ürün yeniden çıkar.`} onConfirm={() => send.mutate({ path: `/invoices/returns/${r.id}/cancel` })} />} />)}
      {q.data && !q.data.returns.length && <p className="muted">İade yazılmadı.</p>}
    </Card>
  );
}

export function InvoiceReturnPage() {
  const { id } = useParams();
  const navigate = useNavigate();
  const q = useGet<ReturnView>(`/invoices/${id}/returns`);
  const send = useSend('İade faturası yazıldı');
  const [date, setDate] = useState(today());
  const [reason, setReason] = useState('');
  const [restock, setRestock] = useState(true);
  const [mode, setMode] = useState<'iade' | 'fark'>('iade');
  const diff = mode === 'fark';
  if (!q.data) return <Page title="İade yaz" back={`/faturalar/${id}`}><Loaded q={q}>{() => null}</Loaded></Page>;
  return (
    <LineQtyPage key={mode} title={diff ? 'Fiyat farkı yaz' : 'İade yaz'} sub={diff ? 'Ürün geri gelmeden birim fiyattan düşülen tutar' : 'Faturanın geri alınan kalemleri'} back={`/faturalar/${id}`} submit={diff ? 'Fiyat farkını kaydet' : 'İadeyi kaydet'} busy={send.isPending}
      priceLabel={diff ? 'Birim başına fark (₺)' : undefined}
      top={<Chips value={mode} onChange={setMode} options={[['iade', 'Ürün ya da hizmet iadesi'], ['fark', 'Fiyat farkı']]} />}
      lines={q.data.lines.map((l) => ({ id: l.lineId, label: l.description, max: diff ? l.qty : l.left, unit: l.unit, hint: `birim fiyat ${money(l.unitPrice)}` }))}
      onSubmit={(lines) => send.mutate({ path: `/invoices/${id}/returns`, body: { date, reason: reason || null, restock: restock && !diff, lines: lines.map((l) => ({ lineId: l.lineId, qty: l.qty, priceDiff: diff ? l.price : null })) } }, { onSuccess: () => navigate(`/faturalar/${id}`, { replace: true }) })}>
      <div className="card form">
        <div className="cell half field"><label htmlFor="iade-tarih">İade tarihi *</label><input id="iade-tarih" type="date" max={today()} value={date} onChange={(e) => setDate(e.target.value)} /></div>
        <div className="cell half field"><label htmlFor="iade-neden">Neden</label><input id="iade-neden" value={reason} maxLength={300} onChange={(e) => setReason(e.target.value)} /></div>
        {!diff && <label className="check cell"><input type="checkbox" checked={restock} onChange={(e) => setRestock(e.target.checked)} /><span>Ürünler stoğa dönsün<small>Geri gelen ürün satılabilir stoğa girer. Hizmet iadesinde ya da ürün geri gelmiyorsa kapatın.</small></span></label>}
      </div>
      <p className="muted">İade müşterinin borcundan düşer. Fatura zaten ödenmişse müşteri alacaklı kalır; parayı geri vermek için müşteri sayfasındaki "Para iadesi yap" kullanılır.</p>
    </LineQtyPage>
  );
}

// ---- Tedarikçiye iade

interface PurchaseReturnView { lines: { lineId: number; description: string; unit: string; unitPrice: number; useKind: string; left: number }[];
  returns: { id: number; no: string; date: string; reason: string | null; total: number; status: 'ISSUED' | 'CANCELLED' }[] }

export function PurchaseReturnsCard({ purchaseId, posted }: { purchaseId: number; posted: boolean }) {
  const q = useGet<PurchaseReturnView>(`/purchases/${purchaseId}/returns`);
  const send = useSend('İade iptal edildi');
  const can = posted && (q.data?.lines ?? []).some((l) => l.left > 0);
  if (!posted && !(q.data?.returns.length)) return null;
  return (
    <Card title="Tedarikçiye iade" sub="Geri gönderilen kalemler; tedarikçiye borcunuz düşer" action={can && <Link className="btn small" to={`/alislar/${purchaseId}/iade`}>İade yaz</Link>}>
      {(q.data?.returns ?? []).map((r) => <Row key={r.id} faded={r.status === 'CANCELLED'} title={`${r.no}, ${money(r.total)}`} sub={[day(r.date), r.reason, r.status === 'CANCELLED' && 'iptal edildi'].filter(Boolean).join(' · ')}
        right={r.status === 'ISSUED' && <ConfirmButton className="btn small" label="İptal et" confirm="İptal et" disabled={send.isPending} question={`${r.no} iptal edilecek: borç geri yazılır, stoktan çıkan ürün yeniden girer.`} onConfirm={() => send.mutate({ path: `/purchases/returns/${r.id}/cancel` })} />} />)}
      {q.data && !q.data.returns.length && <p className="muted">İade yazılmadı.</p>}
    </Card>
  );
}

export function PurchaseReturnPage() {
  const { id } = useParams();
  const navigate = useNavigate();
  const q = useGet<PurchaseReturnView>(`/purchases/${id}/returns`);
  const send = useSend('Tedarikçiye iade yazıldı');
  const [date, setDate] = useState(today());
  const [reason, setReason] = useState('');
  if (!q.data) return <Page title="Tedarikçiye iade" back={`/alislar/${id}`}><Loaded q={q}>{() => null}</Loaded></Page>;
  return (
    <LineQtyPage title="Tedarikçiye iade" sub="Geri gönderilen kalemler" back={`/alislar/${id}`} submit="İadeyi kaydet" busy={send.isPending}
      lines={q.data.lines.map((l) => ({ id: l.lineId, label: l.description, max: l.left, unit: l.unit, hint: l.useKind === 'STOCK' ? 'stoktan çıkar' : 'yalnızca borç düşer' }))}
      onSubmit={(lines) => send.mutate({ path: `/purchases/${id}/returns`, body: { date, reason: reason || null, lines: lines.map((l) => ({ lineId: l.lineId, qty: l.qty })) } }, { onSuccess: () => navigate(`/alislar/${id}`, { replace: true }) })}>
      <div className="card form">
        <div className="cell half field"><label htmlFor="aia-tarih">İade tarihi *</label><input id="aia-tarih" type="date" max={today()} value={date} onChange={(e) => setDate(e.target.value)} /></div>
        <div className="cell half field"><label htmlFor="aia-neden">Neden</label><input id="aia-neden" value={reason} maxLength={300} onChange={(e) => setReason(e.target.value)} /></div>
      </div>
      <p className="muted">Stoğa girmiş ürün stoktan çıkar; bu arada satılmış ya da kullanılmışsa iade edilemez.</p>
    </LineQtyPage>
  );
}

// ---- Sevk irsaliyesi

interface DeliveryView { state: 'NONE' | 'PARTIAL' | 'FULL'; lines: { lineId: number; description: string; qty: number; unit: string; delivered: number; left: number; shelf: string | null }[];
  deliveries: { id: number; no: string; date: string; address: string | null; carrier: string | null; note: string | null; status: 'ISSUED' | 'CANCELLED'; lines: { description: string; qty: number; unit: string }[] }[] }
const DELIVERY: Record<string, [string, string]> = { NONE: ['Teslim edilmedi', 'gray'], PARTIAL: ['Kısmen teslim edildi', 'amber'], FULL: ['Tamamı teslim edildi', 'green'] };

/** Satış sayfasındaki teslimat kartı; yalnızca "Sevk irsaliyesi" özelliği açıkken görünür. */
export function DeliveriesCard({ saleId, customer, active }: { saleId: number; customer: { title: string; address?: string | null }; active: boolean }) {
  const on = useFeature('sevk');
  const q = useGet<DeliveryView>(`/sales/${saleId}/deliveries`, on && active);
  const send = useSend('İrsaliye iptal edildi');
  if (!on || !active) return null;
  const v = q.data;
  return (
    <Card title="Teslimat" sub="Satışın irsaliyeyle teslim edilen kalemleri" action={<>{v && <span className={`badge ${DELIVERY[v.state][1]}`}>{DELIVERY[v.state][0]}</span>}{v && v.state !== 'FULL' && <Link className="btn small" to={`/satislar/${saleId}/irsaliye`}>İrsaliye kes</Link>}</>}>
      {(v?.deliveries ?? []).map((d) => <Row key={d.id} faded={d.status === 'CANCELLED'} title={d.no} sub={[day(d.date), d.carrier, d.lines.map((l) => `${num(l.qty)} ${l.unit} ${l.description}`).join(', '), d.status === 'CANCELLED' && 'iptal edildi'].filter(Boolean).join(' · ')}
        right={d.status === 'ISSUED' && <span className="inline"><PrintButton className="btn small" label="Yazdır" doc={{ kind: 'Sevk irsaliyesi', no: d.no, date: d.date, noPrices: true, noVat: true, net: 0, vat: 0, total: 0, note: d.note,
          extra: [...(d.carrier ? [['Taşıyan', d.carrier] as [string, string]] : [])], customer: { title: customer.title, address: d.address ?? customer.address },
          lines: d.lines.map((l) => ({ ...l, unitPrice: 0, vatRate: 0, net: 0 })) }} />
          <Link className="btn small" data-view to={`/satislar/e-irsaliye/${d.id}?satis=${saleId}`}>e-İrsaliye</Link>
          <ConfirmButton className="btn small" label="İptal et" confirm="İptal et" disabled={send.isPending} question={`${d.no} iptal edilecek; kalemleri yeniden teslim edilebilir olur.`} onConfirm={() => send.mutate({ path: `/sales/deliveries/${d.id}/cancel` })} /></span>} />)}
      {v && !v.deliveries.length && <p className="muted">Henüz irsaliye kesilmedi.</p>}
    </Card>
  );
}

export function DeliveryPage() {
  const { id } = useParams();
  const navigate = useNavigate();
  const q = useGet<DeliveryView>(`/sales/${id}/deliveries`);
  const send = useSend('İrsaliye kesildi');
  const [date, setDate] = useState(today());
  const [address, setAddress] = useState('');
  const [carrier, setCarrier] = useState('');
  const [note, setNote] = useState('');
  if (!q.data) return <Page title="İrsaliye kes" back={`/satislar/${id}`}><Loaded q={q}>{() => null}</Loaded></Page>;
  return (
    <LineQtyPage title="İrsaliye kes" sub="Bu sevkte teslim edilen kalemler" back={`/satislar/${id}`} submit="İrsaliyeyi kaydet" busy={send.isPending}
      lines={q.data.lines.map((l) => ({ id: l.lineId, label: l.description, max: l.left, unit: l.unit, hint: [l.shelf && `raf ${l.shelf}`, l.delivered > 0 && `${num(l.delivered)} teslim edildi`].filter(Boolean).join(', ') || undefined }))}
      onSubmit={(lines) => send.mutate({ path: `/sales/${id}/deliveries`, body: { date, address: address || null, carrier: carrier || null, note: note || null, lines: lines.map((l) => ({ lineId: l.lineId, qty: l.qty })) } }, { onSuccess: () => navigate(`/satislar/${id}`, { replace: true }) })}>
      <div className="card form">
        <div className="cell half field"><label htmlFor="irs-tarih">Sevk tarihi *</label><input id="irs-tarih" type="date" max={today()} value={date} onChange={(e) => setDate(e.target.value)} /></div>
        <div className="cell half field"><label htmlFor="irs-tasiyan">Taşıyan</label><input id="irs-tasiyan" value={carrier} maxLength={120} placeholder="Kendi aracımız, kargo firması" onChange={(e) => setCarrier(e.target.value)} /></div>
        <div className="cell field"><label htmlFor="irs-adres">Teslim adresi</label><input id="irs-adres" value={address} maxLength={500} placeholder="Boşsa müşterinin adresi" onChange={(e) => setAddress(e.target.value)} /></div>
        <div className="cell field"><label htmlFor="irs-not">Not</label><input id="irs-not" value={note} maxLength={500} onChange={(e) => setNote(e.target.value)} /></div>
      </div>
    </LineQtyPage>
  );
}

// ---- Müşteri ve tedarikçi kartının bağlanması, mahsup

interface PartnerLink { customerId: number | null; customerTitle: string | null; customerBalance: number | null; supplierId: number | null; supplierTitle: string | null; supplierBalance: number | null; offsetable: number }

/** Aynı firma hem müşteri hem tedarikçiyse iki kart birbirine bağlanır; karşılıklı borç mahsup edilir. Yalnızca Satınalma açıkken görünür. */
export function PartnerCard({ customerId, supplierId }: { customerId?: number; supplierId?: number }) {
  const me = useGet<Me>('/auth/me').data;
  const on = !!me?.modules.includes('satinalma') && me.access.satinalma !== 'NONE';
  const q = useGet<PartnerLink>(customerId ? `/partners/customer/${customerId}` : `/partners/supplier/${supplierId}`, on);
  const customers = useGet<{ id: number; label: string }[]>('/lookup/customers', on && !!supplierId && q.data?.customerId == null);
  const mayOffset = useMay('satinalma.odeme');
  const send = useSend('Kaydedildi');
  if (!on || !q.data) return null;
  const l = q.data;
  if (customerId) return (
    <Card title="Tedarikçi olarak da çalışılıyor mu?" sub="Aynı firmadan alış da yapıyorsanız iki kart bağlanır, karşılıklı borç mahsup edilir">
      {l.supplierId ? <>
        <Row to={`/tedarikciler/${l.supplierId}`} title={l.supplierTitle} sub="Tedarikçi kartı; ona borcumuz" right={money(l.supplierBalance ?? 0)} />
        {mayOffset && l.offsetable > 0 && <div className="actions"><Link className="btn" to={`/musteriler/${customerId}/mahsup`}>Mahsup et ({money(l.offsetable)})</Link></div>}
      </> : <div className="actions"><ConfirmButton className="btn" label="Tedarikçi kartı aç" confirm="Aç" disabled={send.isPending} question="Bu müşteri için tedarikçi kartı açılacak (aynı vergi numaralı tedarikçi varsa ona bağlanır). Cariler ayrı kalır."
        onConfirm={() => send.mutate({ path: `/partners/customer/${customerId}/supplier` })} /></div>}
    </Card>
  );
  return (
    <Card title="Müşteri olarak da çalışılıyor mu?" sub="Aynı firmaya satış da yapıyorsanız iki kart bağlanır">
      {l.customerId ? <>
        <Row to={`/musteriler/${l.customerId}`} title={l.customerTitle} sub="Müşteri kartı; bize borcu" right={money(l.customerBalance ?? 0)} />
        <div className="actions">{mayOffset && l.offsetable > 0 && <Link className="btn" to={`/musteriler/${l.customerId}/mahsup`}>Mahsup et ({money(l.offsetable)})</Link>}
          <ConfirmButton className="btn quiet" label="Bağı kaldır" confirm="Kaldır" disabled={send.isPending} question="İki kartın bağı kalkacak; cariler ve hareketler değişmez." onConfirm={() => send.mutate({ path: `/partners/supplier/${supplierId}/customer`, method: 'PUT' })} /></div>
      </> : <div className="field pad"><label htmlFor="bag-musteri">Müşteri kartına bağla</label><Dropdown id="bag-musteri" label="Müşteri" value={null} filter onChange={(v) => send.mutate({ path: `/partners/supplier/${supplierId}/customer?customerId=${v}`, method: 'PUT' })}
        options={(customers.data ?? []).map((c) => ({ id: c.id, label: c.label }))} /></div>}
    </Card>
  );
}

export function OffsetPage() {
  const { id } = useParams();
  const navigate = useNavigate();
  const q = useGet<PartnerLink>(`/partners/customer/${id}`);
  const send = useSend('Mahsup edildi');
  const l = q.data;
  if (!l) return <Page title="Mahsup" back={`/musteriler/${id}`}><Loaded q={q}>{() => null}</Loaded></Page>;
  return <FormPage title="Karşılıklı borç mahsubu" sub={`${l.customerTitle}: bize borcu ${money(l.customerBalance ?? 0)}, ona borcumuz ${money(l.supplierBalance ?? 0)}`} submit="Mahsup et" busy={send.isPending}
    onClose={() => navigate(`/musteriler/${id}`)} initial={{ amount: l.offsetable, date: today() }}
    fields={[{ name: 'amount', label: 'Mahsup edilecek tutar (₺)', type: 'number', required: true, half: true, hint: `En çok ${money(l.offsetable)}` }, { name: 'date', label: 'Tarih', type: 'date', required: true, half: true }, { name: 'note', label: 'Açıklama' }]}
    extra={<p className="muted">Müşterinin borcu ve tedarikçiye borcunuz aynı tutar kadar düşer. Kasaya ve bankaya para girmez, çıkmaz; iki hesapta da "Mahsup" olarak görünür.</p>}
    onSubmit={(v) => send.mutate({ path: `/partners/customer/${id}/offset`, body: v }, { onSuccess: () => navigate(`/musteriler/${id}?t=hareket`, { replace: true }) })} />;
}

// ---- Müşterinin fiyat listesi

interface Prices { listId: number | null; listName: string | null }

/** Müşteri sayfasında fiyat listesi seçimi; yalnızca "Fiyat listeleri" özelliği açıkken görünür. */
export function PriceListPicker({ customer }: { customer: Customer }) {
  // Fiyat listesi Satış'ındır: satışı göremeyen müşteri sorumlusuna kutu çıkmaz, listeyi değiştirme izni olmayan yalnızca görür
  const sees = useGet<Me>('/auth/me').data?.access.satis;
  const on = useFeature('fiyat-listesi') && !!sees && sees !== 'NONE';
  const edits = useMay('satis.fiyat');
  const lists = useGet<{ id: number; name: string; active: boolean }[]>('/price-lists', on);
  const current = useGet<Prices>(`/price-lists/prices?customerId=${customer.id}`, on);
  const send = useSend('Fiyat listesi kaydedildi');
  if (!on) return null;
  return (
    <Card title="Fiyat listesi" sub="Bu müşteriye satışta fiyatlar seçilen listeden önerilir" action={<Link className="btn small" to="/fiyat-listeleri">Listeler</Link>}>
      <div className="field pad"><Dropdown label="Fiyat listesi" value={current.data?.listId ?? ''} disabled={send.isPending || !edits}
        onChange={(v) => send.mutate({ path: `/price-lists/customer/${customer.id}${v === '' ? '' : `?listId=${v}`}`, method: 'PUT' })}
        options={[{ id: '', label: 'Yok, ürünün kendi fiyatı' }, ...(lists.data ?? []).filter((l) => l.active || l.id === current.data?.listId).map((l) => ({ id: l.id, label: l.name }))]} /></div>
    </Card>
  );
}

// ---- Ürünün raf yeri

/** Ürün sayfasında depodaki raf yeri; yalnızca "Sevk irsaliyesi" özelliği açıkken görünür. İrsaliye hazırlanırken satırın yanında yazar. */
export function ShelfCard({ productId }: { productId: number }) {
  const on = useFeature('sevk');
  const q = useGet<{ shelf: string | null }>(`/sales/shelf/${productId}`, on);
  const send = useSend('Raf yeri kaydedildi');
  const [text, setText] = useState<string | null>(null);
  if (!on) return null;
  const value = text ?? q.data?.shelf ?? '';
  return (
    <Card title="Raf yeri" sub="Ürünün depoda durduğu yer; irsaliye hazırlanırken görünür">
      <div className="field pad"><input aria-label="Raf yeri" value={value} maxLength={60} placeholder="Örn. A-3, üst raf" onChange={(e) => setText(e.target.value)} /></div>
      {text != null && text !== (q.data?.shelf ?? '') && <div className="actions"><button className="btn primary" disabled={send.isPending} onClick={() => send.mutate({ path: `/sales/shelf/${productId}`, method: 'PUT', body: { shelf: text || null } }, { onSuccess: () => setText(null) })}>Kaydet</button></div>}
    </Card>
  );
}
