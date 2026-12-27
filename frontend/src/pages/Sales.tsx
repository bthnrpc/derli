import { useState } from 'react';
import { Link, useNavigate, useParams, useSearchParams } from 'react-router-dom';
import { type Contract, type Customer, type Me, type Option, type ProductOption, type SiteOption, useDebounced, useGet, usePage, useSend, useVatRates, useMay } from '../api';
import { Dropdown } from '../select';
import { type DocData, PrintButton } from '../doc';
import { FilterBox } from '../filter';
import { day, editNumber, money, num, parseNumber, today } from '../format';
import { Card, ConfirmButton, Facts, Loaded, Page, Row, Picker, Stat, Table, useSort } from '../ui';
import { RecordSide } from './Collab';
import { DeliveriesCard } from './Partials';
import { DocUnitsCard } from './Units';
import { PortalAnswer } from './Portal';
import { type PriceItem, listPrice } from './PriceLists';

export interface Sale {
  id: number; no: string; customerId: number; customerTitle: string; status: 'QUOTE' | 'CONFIRMED' | 'DONE' | 'CANCELLED'; orderDate: string; validUntil: string | null; note: string | null; movedStock: boolean;
  net: number; vat: number; total: number; invoiceId: number | null; invoiceNo: string | null; invoiceStatus: string | null; createdBy: string; branchId: number; contractId: number | null; siteId: number | null; siteName: string | null;
  /** Satış bir sektör modülünün kaydından geldiyse (servis kaydı gibi) kaynağı; o zaman satış ekranından yönetilmez. */
  sourceKind: string | null; sourceId: number | null; sourceNo: string | null;
}
/** Cari satış olarak tamamlanan satışta KDV olmaz: tutarı KDV'siz toplamdır. */
const amount = (s: Sale) => (s.status === 'DONE' ? s.net : s.total);
interface SaleLine { id: number; productId: number | null; description: string; qty: number; unit: string; unitPrice: number; vatRate: number; net: number }
interface Detail { sale: Sale; lines: SaleLine[]; openAmount: number }

const invoiced = (s: Sale) => s.invoiceId != null && s.invoiceStatus !== 'CANCELLED';
/** Durum: teklif, fatura bekliyor, faturalandı, tamamlandı (fatura kesilmeyecek), iptal. */
const stage = (s: Sale): [string, string, string] => s.status === 'CANCELLED' ? ['iptal', 'İptal', 'gray'] : s.status === 'DONE' ? ['tamam', 'Cari satış', 'green'] : s.status === 'QUOTE' ? ['teklif', 'Teklif', 'amber'] : invoiced(s) ? ['faturali', 'Faturalandı', 'green'] : ['satis', 'Fatura bekliyor', 'blue'];
const Stage = ({ s }: { s: Sale }) => <span className={`badge ${stage(s)[2]}`}>{stage(s)[1]}</span>;

/** Teklif ve satışlar: aşama süzgeci, arama, sıralama ve tutar özetleri sunucuda hesaplanır; kayıtlar sayfa sayfa gelir. */
export function Sales() {
  const [q, setQ] = useState(() => new URLSearchParams(window.location.search).get('q') ?? ''); // adresteki arama: soruyla sor kutusu listeyi aranmış açar
  const [f, setF] = useState('acik');
  const sorting = useSort();
  const page = usePage<Sale, { stages: { key: string; count: number; amount: number }[] }>('/sales/page', { q: useDebounced(q), f, ...sorting.params });
  const of = (k: string) => page.facets?.stages.find((x) => x.key === k);
  const count = (k: string) => of(k)?.count ?? 0;
  const sum = (k: string) => of(k)?.amount ?? 0;
  return (
    <Page title="Satışlar" action={<><Link className="btn small" to="/satislar/teklif">Yeni teklif</Link><Link className="btn primary small" to="/satislar/yeni">Yeni satış</Link></>}>
      <FilterBox q={q} onQ={setQ} placeholder="Müşteri, satış ya da fatura no ara" groups={[{ label: 'Durum', value: f, onChange: setF, base: 'hepsi',
        options: [['acik', 'İptal hariç'], ['teklif', 'Teklif', count('teklif')], ['satis', 'Fatura bekliyor', count('satis')], ['faturali', 'Faturalandı', count('faturali')], ['tamam', 'Cari satış', count('tamam')], ['iptal', 'İptal', count('iptal')], ['hepsi', 'Tümü']] }]} />
      <div className="stats"><Stat label="Açık teklif" value={money(sum('teklif'))} hint={`${count('teklif')} teklif`} /><Stat label="Fatura bekleyen" value={money(sum('satis'))} hint={`${count('satis')} satış`} alert={count('satis') > 0} /><Stat label="Faturalı" value={money(sum('faturali'))} hint={`${count('faturali')} satış, KDV dahil`} /><Stat label="Cari satış" value={money(sum('tamam'))} hint={`${count('tamam')} satış, KDV yok`} /></div>
      <Loaded q={page.q}>{() => <Table rows={page.rows} rowKey={(s) => s.id} to={(s) => `/satislar/${s.id}`} csv="satislar" empty="Bu seçimle kayıt yok." paged={{ ...page, sort: sorting.sort, onSort: sorting.setSort }}
        columns={[{ head: 'No', cell: (s) => <>{s.no}{s.sourceNo && <small>{s.sourceNo}</small>}</>, text: (s) => (s.sourceNo ? `${s.no} (${s.sourceNo})` : s.no), sortKey: 'no' }, { head: 'Müşteri', cell: (s) => s.customerTitle, text: (s) => s.customerTitle, sortKey: 'customer' },
          { head: 'Tarih', cell: (s) => day(s.orderDate), text: (s) => s.orderDate, sortKey: 'date' }, { head: 'Durum', cell: (s) => <Stage s={s} />, text: (s) => stage(s)[1], sortKey: 'status' },
          { head: 'Fatura', cell: (s) => (invoiced(s) ? s.invoiceNo ?? 'Taslak' : ''), text: (s) => s.invoiceNo ?? '' }, { head: 'Toplam', num: true, cell: (s) => money(amount(s)), text: amount, sortKey: 'total' }]}
        phone={(s) => ({ title: s.customerTitle, sub: `${s.no}, ${day(s.orderDate)}`, right: <>{money(amount(s))}<Stage s={s} /></> })} />}</Loaded>
    </Page>
  );
}

/** vat: satırın KDV oranı; ürün seçilince ürünün oranı gelir, gerekirse satırda değiştirilir. */
interface Line { key: number; productId: number | null; description: string; qty: string; price: string; vat: string }
let lineKey = 0;
const emptyLine = (): Line => ({ key: ++lineKey, productId: null, description: '', qty: '1', price: '', vat: '20' });

/** Teklif ya da satış girişi. Satışta "stoktan düş" kapatılırsa eski bir kayıt stoğa ve faturaya dokunmadan girilir. */
export function NewSaleOrder({ quote }: { quote?: boolean }) {
  const [params] = useSearchParams();
  const navigate = useNavigate();
  const customers = useGet<Option[]>('/lookup/customers');
  const products = useGet<ProductOption[]>('/lookup/products');
  const [customerId, setCustomer] = useState<number | null>(Number(params.get('musteri')) || null);
  const [date, setDate] = useState(today());
  const [validUntil, setValid] = useState('');
  const [note, setNote] = useState('');
  const [moveStock, setMove] = useState(true);
  const [done, setDone] = useState(false);
  // Sözleşme Teknik servis modülünün kaydıdır; modül açık değilse satışta hiç sorulmaz
  const servis = !!useGet<Me>('/auth/me').data?.modules.includes('servis');
  const contracts = useGet<Contract[]>('/contracts', servis);
  const [contractId, setContract] = useState<number | null>(null);
  // Müşterinin şubesi varsa satışın hangi şubeye yapıldığı seçilir; şubenin açık borcu buradan hesaplanır
  const sites = (useGet<SiteOption[]>('/lookup/customer-sites').data ?? []).filter((x) => x.customerId === customerId);
  const [siteId, setSite] = useState<number | null>(null);
  const rates = useVatRates();
  const owned = (contracts.data ?? []).filter((x) => x.active && x.customerId === customerId);
  const [lines, setLines] = useState<Line[]>(() => [emptyLine()]);
  const customer = useGet<Customer>(`/customers/${customerId}`, !!customerId);
  const send = useSend<Detail>(quote ? 'Teklif kaydedildi' : 'Satış kaydedildi');
  const patch = (key: number, p: Partial<Line>) => setLines((x) => x.map((l) => (l.key === key ? { ...l, ...p } : l)));
  // Müşterinin fiyat listesi varsa fiyat oradan önerilir; elle değiştirilen fiyata dokunulmaz
  const prices = useGet<{ listName: string | null; items: PriceItem[] }>(`/price-lists/prices?customerId=${customerId}`, !!customerId).data;
  const priceOf = (x: ProductOption, qty: string) => editNumber(listPrice(prices?.items ?? [], x, parseNumber(qty) || 1) ?? x.salePrice);
  const parsed = lines.map((l) => ({ productId: l.productId, description: l.description.trim() || null, qty: parseNumber(l.qty), unitPrice: parseNumber(l.price), vatRate: Number(l.vat) }));
  const valid = !!customerId && !!date && parsed.every((l) => (l.productId || l.description) && l.qty && l.unitPrice != null);
  const total = parsed.reduce((s, l) => s + (l.qty ?? 0) * (l.unitPrice ?? 0), 0);
  const c = customerId ? customer.data : undefined;
  return (
    <Page title={quote ? 'Yeni teklif' : 'Yeni satış'} sub={quote ? 'Onaylanınca satışa döner; stok ve cari teklifle değişmez.' : 'Fatura ayrı adımdır; satışı kaydettikten sonra istediğiniz zaman oluşturursunuz.'} back="/satislar" narrow>
      <div className="card form">
        <div className="cell"><Picker label="Müşteri" required options={customers.data ?? []} value={customerId} onChange={(v) => { setCustomer(v); setContract(null); setSite(null); }} /></div>
        {sites.length > 0 && <div className="cell"><Picker label="Müşterinin şubesi" options={sites} value={siteId} onChange={setSite} /></div>}
        {servis && owned.length > 0 && <div className="cell"><Picker label="Sözleşme (varsa)" options={owned.map((x) => ({ id: x.id, label: x.deviceLabel, hint: `${day(x.startOn)} – ${day(x.endOn)}` }))} value={contractId} onChange={setContract} /></div>}
        <div className="field cell half"><label htmlFor="s-date">Tarih</label><input id="s-date" type="date" value={date} onChange={(e) => setDate(e.target.value)} /></div>
        {quote && <div className="field cell half"><label htmlFor="s-valid">Geçerlilik tarihi</label><input id="s-valid" type="date" value={validUntil} onChange={(e) => setValid(e.target.value)} /></div>}
        {!quote && c?.creditLimit != null && c.balance + total > c.creditLimit && <p className="form-error cell">Bu satışla müşterinin risk limiti ({money(c.creditLimit)}) aşılıyor. Bakiye: {money(c.balance)}</p>}
      </div>
      <Card title="Kalemler" sub={prices?.listName ? `Bu müşteriye ${prices.listName} uygulanıyor: ürün seçince fiyat listeden gelir, satırda değiştirebilirsiniz` : 'Ürün seçin ya da ürünü olmayan iş için yalnızca açıklama yazın'}>
        {lines.map((l) => {
          const p = products.data?.find((x) => x.id === l.productId);
          return (
            <div className="sale-line order" key={l.key}>
              <Picker label="Ürün" options={(products.data ?? []).map((x) => ({ id: x.id, label: x.label, hint: `${num(x.stockQty)} ${x.unit}` }))} value={l.productId} onChange={(v) => { const picked = products.data?.find((x) => x.id === v); patch(l.key, { productId: v, price: picked ? priceOf(picked, l.qty) : l.price, vat: picked ? String(picked.vatRate) : l.vat }); }} />
              <div className="field"><label htmlFor={`d${l.key}`}>Açıklama</label><input id={`d${l.key}`} value={l.description} maxLength={300} placeholder={p ? 'Ürün adı kullanılır' : 'Örnek: Kurulum hizmeti'} onChange={(e) => patch(l.key, { description: e.target.value })} /></div>
              <div className="field"><label htmlFor={`q${l.key}`}>Miktar{p && ` (stok ${num(p.stockQty)})`}</label><input id={`q${l.key}`} inputMode="decimal" value={l.qty} onChange={(e) => patch(l.key, { qty: e.target.value, ...(p && l.price === priceOf(p, l.qty) ? { price: priceOf(p, e.target.value) } : {}) })} /></div>
              <div className="field"><label htmlFor={`p${l.key}`}>{p && prices?.listName && listPrice(prices.items, p, parseNumber(l.qty) || 1) != null && l.price === priceOf(p, l.qty) ? 'Liste fiyatı (₺)' : 'Birim fiyat (₺)'}</label><input id={`p${l.key}`} inputMode="decimal" value={l.price} title={p && prices?.listName && listPrice(prices.items, p, parseNumber(l.qty) || 1) != null ? `${prices.listName}: ${priceOf(p, l.qty)} ₺` : undefined} onChange={(e) => patch(l.key, { price: e.target.value })} /></div>
              <div className="field"><label htmlFor={`v${l.key}`}>KDV</label><Dropdown id={`v${l.key}`} label="KDV oranı" value={l.vat} onChange={(v) => patch(l.key, { vat: String(v) })} options={(rates.some((r) => r.value === l.vat) ? rates : [...rates, { value: l.vat, label: `%${l.vat}` }]).map((r) => ({ id: r.value, label: r.label }))} /></div>
              <button className="icon-btn" aria-label="Satırı kaldır" disabled={lines.length === 1} onClick={() => setLines((x) => x.filter((y) => y.key !== l.key))}>×</button>
            </div>
          );
        })}
        <div className="actions"><button className="btn" onClick={() => setLines((x) => [...x, emptyLine()])}>Kalem ekle</button></div>
      </Card>
      <div className="card form">
        {!quote && <label className="check cell"><input type="checkbox" checked={moveStock} onChange={(e) => setMove(e.target.checked)} /><span>Ürünleri stoktan düş<small>Ürün zaten stoktan çıkmışsa ya da stok takibi yapmıyorsanız kapatın.</small></span></label>}
        {!quote && <label className="check cell"><input type="checkbox" checked={done} onChange={(e) => setDone(e.target.checked)} /><span>Cari satış (fatura kesilmeyecek)<small>Satış "Cari satış" olarak kaydedilir, fatura bekleyenler listesine girmez ve müşteriye KDV'siz tutar borç yazılır (cari satışta KDV olmaz). Sonradan yeniden açıp fatura kesebilirsiniz.</small></span></label>}
        <div className="field cell"><label htmlFor="s-note">Not</label><textarea id="s-note" rows={2} maxLength={1000} value={note} onChange={(e) => setNote(e.target.value)} placeholder="Belgede görünür" /></div>
      </div>
      <Card><Facts items={[['Toplam (KDV hariç)', <b key="t">{money(total)}</b>]]} /></Card>
      <div className="dock"><button className="btn primary" disabled={!valid || send.isPending}
        onClick={() => send.mutate({ path: '/sales', body: { customerId, date, validUntil: validUntil || null, note, quote: !!quote, moveStock, done: !quote && done, contractId, siteId, lines: parsed } }, { onSuccess: (d) => navigate(`/satislar/${d.sale.id}`, { replace: true }) })}>{quote ? 'Teklifi kaydet' : 'Satışı kaydet'}</button></div>
    </Page>
  );
}

export function SalePage() {
  const { id } = useParams();
  const mayBill = useMay('satis.fatura'), mayCollect = useMay('musteri.tahsilat');
  const servis = !!useGet<Me>('/auth/me').data?.modules.includes('servis');
  const portalMe = useGet<Me>('/auth/me').data;
  const navigate = useNavigate();
  const q = useGet<Detail>(`/sales/${id}`);
  const customer = useGet<Customer>(`/customers/${q.data?.sale.customerId}`, !!q.data);
  const send = useSend<Detail>('Kaydedildi');
  const bill = useSend<{ invoiceId: number }>('Fatura taslağı oluşturuldu');
  const d = q.data;
  if (!d) return <Page title="Satış" back="/satislar"><Loaded q={q}>{() => null}</Loaded></Page>;
  const s = d.sale;
  // Cari satış olarak tamamlanan satışta KDV yoktur: ekranda da belgede de KDV'siz tutar görünür
  const noVat = s.status === 'DONE';
  const doc: DocData = { noVat, kind: s.status === 'QUOTE' ? 'Teklif' : 'Satış', no: s.no, date: s.orderDate, extra: s.validUntil ? [['Geçerlilik', day(s.validUntil)]] : [], note: s.note, net: s.net, vat: noVat ? 0 : s.vat, total: amount(s), lines: d.lines,
    ref: { kind: 'SALE', id: s.id }, email: customer.data?.email,
    customer: { title: s.customerTitle, taxNo: customer.data?.taxNo, taxOffice: customer.data?.taxOffice, address: customer.data?.address } };
  const confirm = (moveStock: boolean) => send.mutate({ path: `/sales/${s.id}/confirm`, body: { moveStock } });
  return (
    <Page title={s.no} sub={s.sourceNo ? `${s.customerTitle}, ${s.sourceNo} kaydından` : s.customerTitle} back="/satislar" action={<>
      <Stage s={s} /><PrintButton doc={doc} />
      {s.status === 'QUOTE' && <ConfirmButton className="btn small primary" label="Onayla" confirm="Satışa çevir" question="Teklif satışa dönsün ve ürünler stoktan düşsün mü?" onConfirm={() => confirm(true)} disabled={send.isPending} />}
      {s.sourceKind === 'SERVICE' && servis && <Link className="btn small" to={`/servis/${s.sourceId}`}>Servis kaydını aç</Link>}
      {mayBill && !s.sourceKind && s.status === 'CONFIRMED' && !invoiced(s) && <button className="btn small primary" disabled={bill.isPending} onClick={() => bill.mutate({ path: `/sales/${s.id}/invoice` }, { onSuccess: (r) => navigate(`/faturalar/${r.invoiceId}`) })}>Fatura oluştur</button>}
      {!s.sourceKind && s.status === 'CONFIRMED' && !invoiced(s) && <ConfirmButton className="btn small" label="Cari satış olarak tamamla" confirm="Tamamla" question={`Bu satışa fatura kesilmeyecek ve fatura bekleyenler listesinden çıkacak. Müşteriye ${money(s.net)} borç yazılır (cari satışta ve cari serviste KDV eklenmez).`} onConfirm={() => send.mutate({ path: `/sales/${s.id}/done` })} disabled={send.isPending} />}
      {!s.sourceKind && s.status === 'DONE' && <button className="btn small" disabled={send.isPending} onClick={() => send.mutate({ path: `/sales/${s.id}/reopen` })}>Yeniden aç</button>}
      {invoiced(s) && <Link className="btn small" to={`/faturalar/${s.invoiceId}`}>Faturayı aç</Link>}
      {s.status !== 'QUOTE' && s.status !== 'CANCELLED' && mayCollect && <Link className="btn small" to={`/musteriler/${s.customerId}?s=tahsilat&${invoiced(s) ? `belge=INVOICE:${s.invoiceId}` : `belge=${s.sourceKind === 'SERVICE' ? `TICKET:${s.sourceId}` : `SALE:${s.id}`}&tutar=${s.status === 'DONE' ? d.openAmount : s.total}`}`}>Tahsilat gir</Link>}
    </>}>
      <div className="stats"><Stat label="Toplam" value={money(amount(s))} hint={noVat ? 'Cari satış, KDV yok' : `KDV ${money(s.vat)}`} /><Stat label="Tarih" value={day(s.orderDate)} hint={s.validUntil ? `${day(s.validUntil)} tarihine kadar geçerli` : undefined} />
        <Stat label="Stok" value={s.movedStock ? 'Düşüldü' : 'Düşülmedi'} hint={s.status === 'QUOTE' ? 'Onaylanınca düşer' : undefined} /><Stat label="Fatura" value={invoiced(s) ? s.invoiceNo ?? 'Taslak' : 'Yok'} hint={invoiced(s) ? undefined : s.status === 'CONFIRMED' ? 'Henüz oluşturulmadı' : s.status === 'DONE' ? `Kesilmeyecek, kalan borç ${money(d.openAmount)}` : undefined} /></div>
      <PortalAnswer saleId={s.id} me={portalMe} />
      {!mayBill && !s.sourceKind && s.status === 'CONFIRMED' && !invoiced(s) && <p className="who-note">Fatura kesme yetkiniz yok; faturayı yetkili kullanıcı keser.</p>}
      <div className="grid main">
        <div className="stack">
        <Table rows={d.lines} rowKey={(l) => l.id} empty=""
          columns={[{ head: 'Kalem', cell: (l) => l.description }, { head: 'Miktar', num: true, cell: (l) => `${num(l.qty)} ${l.unit}` }, { head: 'Birim fiyat', num: true, cell: (l) => money(l.unitPrice) }, ...(noVat ? [] : [{ head: 'KDV', num: true, cell: (l: SaleLine) => `%${l.vatRate}` }]), { head: 'Tutar', num: true, cell: (l) => money(l.net) }]}
          phone={(l) => ({ title: l.description, sub: `${num(l.qty)} ${l.unit} × ${money(l.unitPrice)}${noVat ? '' : `, KDV %${l.vatRate}`}`, right: money(l.net) })} />
          <Card title="Bilgi"><Facts items={[['Müşteri', <Link key="c" className="link-text" to={`/musteriler/${s.customerId}`}>{s.customerTitle}</Link>], ['Sözleşme', s.contractId && <Link key="z" className="link-text" to={`/sozlesmeler/${s.contractId}`}>Sözleşmeyi aç</Link>], ['Müşteri şubesi', s.siteName], ['Kaydeden', s.createdBy], ...(noVat ? [] : [['Ara toplam', money(s.net)], ['KDV', money(s.vat)]] as [string, string][]), [noVat ? 'Toplam (KDV yok)' : 'Genel toplam', <b key="t">{money(amount(s))}</b>]]} /></Card>
          {/* Teknik servis modülü açıksa satılan ürün müşterinin cihazı olarak kaydedilebilir (seri no gerektiği için kendiliğinden açılmaz) */}
          {servis && s.status !== 'QUOTE' && s.status !== 'CANCELLED' && d.lines.some((l) => l.productId) && <Card title="Satılan cihazı kaydet" sub="Cihaz kartı açılınca garanti, bakım ve servis geçmişi izlenir">
            {d.lines.filter((l) => l.productId).map((l) => <Row key={l.id} to={`/cihazlar/yeni?musteri=${s.customerId}&satis=${s.id}&urun=${encodeURIComponent(l.description)}`} title={l.description} sub="Seri numarasını yazıp cihaz kartı aç" right="›" />)}
          </Card>}
          <DocUnitsCard kind="SALE" refId={s.id} active={s.status === 'CONFIRMED' || s.status === 'DONE'} />
          <DeliveriesCard saleId={s.id} customer={{ title: s.customerTitle, address: customer.data?.address }} active={s.status === 'CONFIRMED' || s.status === 'DONE'} />
          {s.note && <Card title="Belgedeki not"><p className="pre">{s.note}</p></Card>}
          {s.status !== 'CANCELLED' && <div className="actions">
            {s.status === 'QUOTE' && <button className="btn quiet" disabled={send.isPending} onClick={() => confirm(false)}>Stoktan düşmeden onayla</button>}
            {s.sourceKind ? <p className="muted">Bu satış {s.sourceNo} kaydından geldi; fatura, cari servis olarak kapatma ve iptal o kayıttan yapılır.</p> : <ConfirmButton className="btn danger" label={s.status === 'QUOTE' ? 'Teklifi iptal et' : 'Satışı iptal et'} confirm="İptal et" question={s.movedStock ? 'Satış iptal edilsin mi? Stoktan düşen ürünler geri eklenir.' : 'Kayıt iptal edilsin mi?'} onConfirm={() => send.mutate({ path: `/sales/${s.id}/cancel` })} disabled={send.isPending} />}
          </div>}
        </div>
        <RecordSide entity="SALE" id={s.id} />
      </div>
    </Page>
  );
}
