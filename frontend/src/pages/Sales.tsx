import { useState } from 'react';
import { Link, useNavigate, useParams, useSearchParams } from 'react-router-dom';
import { type Contract, type Customer, type Me, type Option, type ProductOption, useGet, useSend } from '../api';
import { type DocData, PrintButton } from '../doc';
import { FilterBox } from '../filter';
import { day, editNumber, fold, money, num, parseNumber, today } from '../format';
import { Card, ConfirmButton, Facts, Loaded, Page, Row, Picker, Stat, Table } from '../ui';
import { RecordSide } from './Collab';

export interface Sale {
  id: number; no: string; customerId: number; customerTitle: string; status: 'QUOTE' | 'CONFIRMED' | 'DONE' | 'CANCELLED'; orderDate: string; validUntil: string | null; note: string | null; movedStock: boolean;
  net: number; vat: number; total: number; invoiceId: number | null; invoiceNo: string | null; invoiceStatus: string | null; createdBy: string; branchId: number; contractId: number | null;
}
interface SaleLine { id: number; productId: number | null; description: string; qty: number; unit: string; unitPrice: number; vatRate: number; net: number }
interface Detail { sale: Sale; lines: SaleLine[]; openAmount: number }

const invoiced = (s: Sale) => s.invoiceId != null && s.invoiceStatus !== 'CANCELLED';
/** Durum: teklif, fatura bekliyor, faturalandı, tamamlandı (fatura kesilmeyecek), iptal. */
const stage = (s: Sale): [string, string, string] => s.status === 'CANCELLED' ? ['iptal', 'İptal', 'gray'] : s.status === 'DONE' ? ['tamam', 'Tamamlandı', 'green'] : s.status === 'QUOTE' ? ['teklif', 'Teklif', 'amber'] : invoiced(s) ? ['faturali', 'Faturalandı', 'green'] : ['satis', 'Fatura bekliyor', 'blue'];
const Stage = ({ s }: { s: Sale }) => <span className={`badge ${stage(s)[2]}`}>{stage(s)[1]}</span>;

export function Sales() {
  const list = useGet<Sale[]>('/sales');
  const [q, setQ] = useState('');
  const [f, setF] = useState('acik');
  const all = list.data ?? [];
  const count = (k: string) => all.filter((s) => stage(s)[0] === k).length;
  const rows = all.filter((s) => (f === 'hepsi' ? true : f === 'acik' ? s.status !== 'CANCELLED' : stage(s)[0] === f) && fold(`${s.no} ${s.customerTitle} ${s.invoiceNo ?? ''}`).includes(fold(q)));
  const sum = (k: string) => all.filter((s) => stage(s)[0] === k).reduce((t, s) => t + s.total, 0);
  return (
    <Page title="Satışlar" action={<><Link className="btn small" to="/satislar/teklif">Yeni teklif</Link><Link className="btn primary small" to="/satislar/yeni">Yeni satış</Link></>}>
      <FilterBox q={q} onQ={setQ} placeholder="Müşteri, satış ya da fatura no ara" groups={[{ label: 'Durum', value: f, onChange: setF, base: 'hepsi',
        options: [['acik', 'İptal hariç'], ['teklif', 'Teklif', count('teklif')], ['satis', 'Fatura bekliyor', count('satis')], ['faturali', 'Faturalandı', count('faturali')], ['tamam', 'Tamamlandı', count('tamam')], ['iptal', 'İptal', count('iptal')], ['hepsi', 'Tümü']] }]} />
      <div className="stats"><Stat label="Açık teklif" value={money(sum('teklif'))} hint={`${count('teklif')} teklif`} /><Stat label="Fatura bekleyen" value={money(sum('satis'))} hint={`${count('satis')} satış`} alert={count('satis') > 0} /><Stat label="Faturalanan" value={money(sum('faturali'))} hint={`${count('faturali')} satış`} /></div>
      <Loaded q={list}>{() => <Table rows={rows} rowKey={(s) => s.id} to={(s) => `/satislar/${s.id}`} csv="satislar" empty="Bu seçimle kayıt yok."
        columns={[{ head: 'No', cell: (s) => s.no, text: (s) => s.no, sort: (s) => s.no }, { head: 'Müşteri', cell: (s) => s.customerTitle, text: (s) => s.customerTitle, sort: (s) => s.customerTitle },
          { head: 'Tarih', cell: (s) => day(s.orderDate), text: (s) => s.orderDate, sort: (s) => s.orderDate }, { head: 'Durum', cell: (s) => <Stage s={s} />, text: (s) => stage(s)[1], sort: (s) => stage(s)[1] },
          { head: 'Fatura', cell: (s) => (invoiced(s) ? s.invoiceNo ?? 'Taslak' : ''), text: (s) => s.invoiceNo ?? '' }, { head: 'Toplam', num: true, cell: (s) => money(s.total), text: (s) => s.total, sort: (s) => s.total }]}
        phone={(s) => ({ title: s.customerTitle, sub: `${s.no}, ${day(s.orderDate)}`, right: <>{money(s.total)}<Stage s={s} /></> })} />}</Loaded>
    </Page>
  );
}

interface Line { key: number; productId: number | null; description: string; qty: string; price: string }
let lineKey = 0;
const emptyLine = (): Line => ({ key: ++lineKey, productId: null, description: '', qty: '1', price: '' });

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
  const owned = (contracts.data ?? []).filter((x) => x.active && x.customerId === customerId);
  const [lines, setLines] = useState<Line[]>(() => [emptyLine()]);
  const customer = useGet<Customer>(`/customers/${customerId}`, !!customerId);
  const send = useSend<Detail>(quote ? 'Teklif kaydedildi' : 'Satış kaydedildi');
  const patch = (key: number, p: Partial<Line>) => setLines((x) => x.map((l) => (l.key === key ? { ...l, ...p } : l)));
  const parsed = lines.map((l) => ({ productId: l.productId, description: l.description.trim() || null, qty: parseNumber(l.qty), unitPrice: parseNumber(l.price) }));
  const valid = !!customerId && !!date && parsed.every((l) => (l.productId || l.description) && l.qty && l.unitPrice != null);
  const total = parsed.reduce((s, l) => s + (l.qty ?? 0) * (l.unitPrice ?? 0), 0);
  const c = customerId ? customer.data : undefined;
  return (
    <Page title={quote ? 'Yeni teklif' : 'Yeni satış'} sub={quote ? 'Onaylanınca satışa döner; stok ve cari teklifle değişmez.' : 'Fatura ayrı adımdır; satışı kaydettikten sonra istediğiniz zaman oluşturursunuz.'} back="/satislar" narrow>
      <div className="card form">
        <div className="cell"><Picker label="Müşteri" required options={customers.data ?? []} value={customerId} onChange={(v) => { setCustomer(v); setContract(null); }} /></div>
        {servis && owned.length > 0 && <div className="cell"><Picker label="Sözleşme (varsa)" options={owned.map((x) => ({ id: x.id, label: x.deviceLabel, hint: `${day(x.startOn)} – ${day(x.endOn)}` }))} value={contractId} onChange={setContract} /></div>}
        <div className="field cell half"><label htmlFor="s-date">Tarih</label><input id="s-date" type="date" value={date} onChange={(e) => setDate(e.target.value)} /></div>
        {quote && <div className="field cell half"><label htmlFor="s-valid">Geçerlilik tarihi</label><input id="s-valid" type="date" value={validUntil} onChange={(e) => setValid(e.target.value)} /></div>}
        {!quote && c?.creditLimit != null && c.balance + total > c.creditLimit && <p className="form-error cell">Bu satışla müşterinin risk limiti ({money(c.creditLimit)}) aşılıyor. Bakiye: {money(c.balance)}</p>}
      </div>
      <Card title="Kalemler" sub="Ürün seçin ya da ürünü olmayan iş için yalnızca açıklama yazın">
        {lines.map((l) => {
          const p = products.data?.find((x) => x.id === l.productId);
          return (
            <div className="sale-line order" key={l.key}>
              <Picker label="Ürün" options={(products.data ?? []).map((x) => ({ id: x.id, label: x.label, hint: `${num(x.stockQty)} ${x.unit}` }))} value={l.productId} onChange={(v) => patch(l.key, { productId: v, price: v ? editNumber(products.data?.find((x) => x.id === v)?.salePrice) : l.price })} />
              <div className="field"><label htmlFor={`d${l.key}`}>Açıklama</label><input id={`d${l.key}`} value={l.description} maxLength={300} placeholder={p ? 'Ürün adı kullanılır' : 'Örnek: Kurulum hizmeti'} onChange={(e) => patch(l.key, { description: e.target.value })} /></div>
              <div className="field"><label htmlFor={`q${l.key}`}>Miktar{p && ` (stok ${num(p.stockQty)})`}</label><input id={`q${l.key}`} inputMode="decimal" value={l.qty} onChange={(e) => patch(l.key, { qty: e.target.value })} /></div>
              <div className="field"><label htmlFor={`p${l.key}`}>Birim fiyat (₺)</label><input id={`p${l.key}`} inputMode="decimal" value={l.price} onChange={(e) => patch(l.key, { price: e.target.value })} /></div>
              <button className="icon-btn" aria-label="Satırı kaldır" disabled={lines.length === 1} onClick={() => setLines((x) => x.filter((y) => y.key !== l.key))}>×</button>
            </div>
          );
        })}
        <div className="actions"><button className="btn" onClick={() => setLines((x) => [...x, emptyLine()])}>Kalem ekle</button></div>
      </Card>
      <div className="card form">
        {!quote && <label className="check cell"><input type="checkbox" checked={moveStock} onChange={(e) => setMove(e.target.checked)} /><span>Ürünleri stoktan düş<small>Ürün zaten stoktan çıkmışsa ya da stok takibi yapmıyorsanız kapatın.</small></span></label>}
        {!quote && <label className="check cell"><input type="checkbox" checked={done} onChange={(e) => setDone(e.target.checked)} /><span>Fatura kesilmeyecek<small>Satış "Tamamlandı" olarak kaydedilir ve fatura bekleyenler listesine girmez. Geçmiş kayıtları girerken kullanın; sonradan yeniden açıp fatura kesebilirsiniz.</small></span></label>}
        <div className="field cell"><label htmlFor="s-note">Not</label><textarea id="s-note" rows={2} maxLength={1000} value={note} onChange={(e) => setNote(e.target.value)} placeholder="Belgede görünür" /></div>
      </div>
      <Card><Facts items={[['Toplam (KDV hariç)', <b key="t">{money(total)}</b>]]} /></Card>
      <div className="dock"><button className="btn primary" disabled={!valid || send.isPending}
        onClick={() => send.mutate({ path: '/sales', body: { customerId, date, validUntil: validUntil || null, note, quote: !!quote, moveStock, done: !quote && done, contractId, lines: parsed } }, { onSuccess: (d) => navigate(`/satislar/${d.sale.id}`, { replace: true }) })}>{quote ? 'Teklifi kaydet' : 'Satışı kaydet'}</button></div>
    </Page>
  );
}

export function SalePage() {
  const { id } = useParams();
  const servis = !!useGet<Me>('/auth/me').data?.modules.includes('servis');
  const navigate = useNavigate();
  const q = useGet<Detail>(`/sales/${id}`);
  const customer = useGet<Customer>(`/customers/${q.data?.sale.customerId}`, !!q.data);
  const send = useSend<Detail>('Kaydedildi');
  const bill = useSend<{ invoiceId: number }>('Fatura taslağı oluşturuldu');
  const d = q.data;
  if (!d) return <Page title="Satış" back="/satislar"><Loaded q={q}>{() => null}</Loaded></Page>;
  const s = d.sale;
  const doc: DocData = { kind: s.status === 'QUOTE' ? 'Teklif' : 'Satış', no: s.no, date: s.orderDate, extra: s.validUntil ? [['Geçerlilik', day(s.validUntil)]] : [], note: s.note, net: s.net, vat: s.vat, total: s.total, lines: d.lines,
    ref: { kind: 'SALE', id: s.id }, email: customer.data?.email,
    customer: { title: s.customerTitle, taxNo: customer.data?.taxNo, taxOffice: customer.data?.taxOffice, address: customer.data?.address } };
  const confirm = (moveStock: boolean) => send.mutate({ path: `/sales/${s.id}/confirm`, body: { moveStock } });
  return (
    <Page title={s.no} sub={s.customerTitle} back="/satislar" action={<>
      <Stage s={s} /><PrintButton doc={doc} />
      {s.status === 'QUOTE' && <ConfirmButton className="btn small primary" label="Onayla" confirm="Satışa çevir" question="Teklif satışa dönsün ve ürünler stoktan düşsün mü?" onConfirm={() => confirm(true)} disabled={send.isPending} />}
      {s.status === 'CONFIRMED' && !invoiced(s) && <button className="btn small primary" disabled={bill.isPending} onClick={() => bill.mutate({ path: `/sales/${s.id}/invoice` }, { onSuccess: (r) => navigate(`/faturalar/${r.invoiceId}`) })}>Fatura oluştur</button>}
      {s.status === 'CONFIRMED' && !invoiced(s) && <ConfirmButton className="btn small" label="Faturasız tamamla" confirm="Tamamla" question="Bu satışa fatura kesilmeyecek ve fatura bekleyenler listesinden çıkacak. Stok ve müşteri hesabı değişmez." onConfirm={() => send.mutate({ path: `/sales/${s.id}/done` })} disabled={send.isPending} />}
      {s.status === 'DONE' && <button className="btn small" disabled={send.isPending} onClick={() => send.mutate({ path: `/sales/${s.id}/reopen` })}>Yeniden aç</button>}
      {invoiced(s) && <Link className="btn small" to={`/faturalar/${s.invoiceId}`}>Faturayı aç</Link>}
      {s.status !== 'QUOTE' && s.status !== 'CANCELLED' && <Link className="btn small" to={`/musteriler/${s.customerId}?s=tahsilat&${invoiced(s) ? `belge=INVOICE:${s.invoiceId}` : `belge=SALE:${s.id}&tutar=${s.status === 'DONE' ? d.openAmount : s.total}`}`}>Tahsilat gir</Link>}
    </>}>
      <div className="stats"><Stat label="Toplam" value={money(s.total)} hint={`KDV ${money(s.vat)}`} /><Stat label="Tarih" value={day(s.orderDate)} hint={s.validUntil ? `${day(s.validUntil)} tarihine kadar geçerli` : undefined} />
        <Stat label="Stok" value={s.movedStock ? 'Düşüldü' : 'Düşülmedi'} hint={s.status === 'QUOTE' ? 'Onaylanınca düşer' : undefined} /><Stat label="Fatura" value={invoiced(s) ? s.invoiceNo ?? 'Taslak' : 'Yok'} hint={invoiced(s) ? undefined : s.status === 'CONFIRMED' ? 'Henüz oluşturulmadı' : s.status === 'DONE' ? `Kesilmeyecek, kalan borç ${money(d.openAmount)}` : undefined} /></div>
      <div className="grid main">
        <div className="stack">
        <Table rows={d.lines} rowKey={(l) => l.id} empty=""
          columns={[{ head: 'Kalem', cell: (l) => l.description }, { head: 'Miktar', num: true, cell: (l) => `${num(l.qty)} ${l.unit}` }, { head: 'Birim fiyat', num: true, cell: (l) => money(l.unitPrice) }, { head: 'KDV', num: true, cell: (l) => `%${l.vatRate}` }, { head: 'Tutar', num: true, cell: (l) => money(l.net) }]}
          phone={(l) => ({ title: l.description, sub: `${num(l.qty)} ${l.unit} × ${money(l.unitPrice)}`, right: money(l.net) })} />
          <Card title="Bilgi"><Facts items={[['Müşteri', <Link key="c" className="link-text" to={`/musteriler/${s.customerId}`}>{s.customerTitle}</Link>], ['Sözleşme', s.contractId && <Link key="z" className="link-text" to={`/sozlesmeler/${s.contractId}`}>Sözleşmeyi aç</Link>], ['Kaydeden', s.createdBy], ['Ara toplam', money(s.net)], ['KDV', money(s.vat)], ['Genel toplam', <b key="t">{money(s.total)}</b>]]} /></Card>
          {/* Teknik servis modülü açıksa satılan ürün müşterinin cihazı olarak kaydedilebilir (seri no gerektiği için kendiliğinden açılmaz) */}
          {servis && s.status !== 'QUOTE' && s.status !== 'CANCELLED' && d.lines.some((l) => l.productId) && <Card title="Satılan cihazı kaydet" sub="Cihaz kartı açılınca garanti, bakım ve servis geçmişi izlenir">
            {d.lines.filter((l) => l.productId).map((l) => <Row key={l.id} to={`/cihazlar/yeni?musteri=${s.customerId}&urun=${encodeURIComponent(l.description)}`} title={l.description} sub="Seri numarasını yazıp cihaz kartı aç" right="›" />)}
          </Card>}
          {s.note && <Card title="Belgedeki not"><p className="pre">{s.note}</p></Card>}
          {s.status !== 'CANCELLED' && <div className="actions">
            {s.status === 'QUOTE' && <button className="btn quiet" disabled={send.isPending} onClick={() => confirm(false)}>Stoktan düşmeden onayla</button>}
            <ConfirmButton className="btn danger" label={s.status === 'QUOTE' ? 'Teklifi iptal et' : 'Satışı iptal et'} confirm="İptal et" question={s.movedStock ? 'Satış iptal edilsin mi? Stoktan düşen ürünler geri eklenir.' : 'Kayıt iptal edilsin mi?'} onConfirm={() => send.mutate({ path: `/sales/${s.id}/cancel` })} disabled={send.isPending} />
          </div>}
        </div>
        <RecordSide entity="SALE" id={s.id} />
      </div>
    </Page>
  );
}
