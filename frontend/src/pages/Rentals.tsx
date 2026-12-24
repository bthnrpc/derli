import { useState } from 'react';
import { Link, useNavigate, useParams, useSearchParams } from 'react-router-dom';
import { type Me, type Option, type ProductOption, useDebounced, useGet, usePage, useSend, useVatRates, useMay } from '../api';
import { FilterBox } from '../filter';
import { day, money, num, today } from '../format';
import { Card, ConfirmButton, Facts, FormPage, Loaded, Page, Table, useSort, useSub } from '../ui';
import { RecordSide } from './Collab';
import { PERIODS, PeriodsCard, periodName, type SubDetail } from './Subscriptions';

interface Rental { id: number; no: string; customerId: number; customerTitle: string; productId: number; productName: string; qty: number; unit: string; serialNo: string | null; startDay: string; dueDay: string | null;
  returnedOn: string | null; periodMonths: number; price: number; vatRate: number; deposit: number | null; status: 'OUT' | 'RETURNED'; late: boolean; subscriptionId: number | null; subscriptionNo: string | null; nextBill: string | null }
interface Detail { rental: Rental; movedStock: boolean; returnNote: string | null; note: string | null }

const Badge = ({ r }: { r: Rental }) => <span className={`badge ${r.status === 'RETURNED' ? 'gray' : r.late ? 'red' : 'blue'}`}>{r.status === 'RETURNED' ? 'Geri alındı' : r.late ? 'Dönüşü gecikti' : 'Kirada'}</span>;

/** Kiralamalar: müşteride duran, bizim olan ürünler. Kirası abonelikle faturalanır; ürün dönünce stoğa geri girer. */
export function Rentals() {
  const [q, setQ] = useState('');
  const [f, setF] = useState('disarida');
  const sorting = useSort();
  const page = usePage<Rental, { counts: Record<string, number>; sums: { value: number; monthly: number } }>('/rentals/page', { q: useDebounced(q), f, ...sorting.params });
  const c = page.facets?.counts;
  return (
    <Page title="Kiralamalar" action={<Link className="btn primary small" to="/kiralamalar/yeni">Kiraya ver</Link>}
      totals={[['Kiralama', num(page.total)], ['Kiradaki ürün değeri', money(page.facets?.sums.value ?? 0)], ['Aylık kira', money(page.facets?.sums.monthly ?? 0)]]}>
      <FilterBox q={q} onQ={setQ} placeholder="Müşteri, ürün, seri no ya da kiralama no ara" groups={[{ label: 'Durum', value: f, onChange: setF,
        options: [['disarida', 'Kirada', c?.disarida], ['geciken', 'Dönüşü geciken', c?.geciken], ['donen', 'Geri alınan', c?.donen], ['hepsi', 'Tümü']] }]} />
      <Loaded q={page.q}>{() => <Table rows={page.rows} rowKey={(r) => r.id} to={(r) => `/kiralamalar/${r.id}`} csv="kiralamalar" empty="Bu seçimle kiralama yok." faded={(r) => r.status === 'RETURNED'} paged={{ ...page, sort: sorting.sort, onSort: sorting.setSort }}
        columns={[{ head: 'No', cell: (r) => r.no, text: (r) => r.no, sortKey: 'no' }, { head: 'Müşteri', cell: (r) => r.customerTitle, text: (r) => r.customerTitle, sortKey: 'customer' },
          { head: 'Ürün', cell: (r) => <>{r.productName}{r.serialNo && <small>{r.serialNo}</small>}</>, text: (r) => [r.productName, r.serialNo].filter(Boolean).join(' '), sortKey: 'product' },
          { head: 'Verildi', cell: (r) => day(r.startDay), text: (r) => r.startDay, sortKey: 'start' }, { head: 'Dönüş', cell: (r) => (r.returnedOn ? day(r.returnedOn) : r.dueDay ? day(r.dueDay) : 'Süresiz'), text: (r) => r.returnedOn ?? r.dueDay ?? '', sortKey: 'due' },
          { head: 'Kira', num: true, cell: (r) => <>{money(r.price)}<small>{periodName(r.periodMonths)}</small></>, text: (r) => r.price, sortKey: 'price' },
          { head: 'Sıradaki fatura', cell: (r) => (r.status === 'OUT' && r.nextBill ? day(r.nextBill) : ''), text: (r) => r.nextBill ?? '' }, { head: 'Durum', cell: (r) => <Badge r={r} />, text: (r) => (r.status === 'RETURNED' ? 'Geri alındı' : r.late ? 'Dönüşü gecikti' : 'Kirada') }]}
        phone={(r) => ({ title: r.customerTitle, sub: [r.productName, r.serialNo, r.dueDay && `dönüş ${day(r.dueDay)}`].filter(Boolean).join(', '), right: <>{money(r.price)}<Badge r={r} /></> })} />}</Loaded>
    </Page>
  );
}

export function NewRental() {
  const navigate = useNavigate();
  const [params] = useSearchParams();
  const customers = useGet<Option[]>('/lookup/customers').data ?? [];
  const products = useGet<ProductOption[]>('/lookup/products').data ?? [];
  const rates = useVatRates();
  const send = useSend<Detail>('Kiraya verildi');
  return <FormPage title="Kiraya ver" submit="Kiraya ver" busy={send.isPending} onClose={() => navigate(-1)}
    initial={{ customerId: Number(params.get('musteri')) || null, productId: Number(params.get('urun')) || null, qty: 1, startDay: today(), periodMonths: '1', vatRate: '20', moveStock: true }}
    fields={[
      { name: 'customerId', label: 'Müşteri', type: 'pick', required: true, pick: customers.map((c) => ({ id: c.id, label: c.label })) },
      { name: 'productId', label: 'Kiralanan ürün', type: 'pick', required: true, pick: products.map((p) => ({ id: p.id, label: p.label, hint: p.tracked ? `stokta ${num(p.stockQty)} ${p.unit}` : 'stoğu tutulmuyor' })) },
      { name: 'qty', label: 'Adet', type: 'number', required: true, half: true }, { name: 'serialNo', label: 'Seri no', half: true },
      { name: 'startDay', label: 'Verildiği gün', type: 'date', required: true, half: true }, { name: 'dueDay', label: 'Planlanan dönüş', type: 'date', half: true, hint: 'Boşsa süresiz; günü geçince listede "gecikti" görünür.' },
      { name: 'price', label: 'Kira bedeli (₺)', type: 'number', required: true, half: true, hint: 'Bir dönemin toplam kirası, KDV hariç' },
      { name: 'periodMonths', label: 'Ne sıklıkla faturalanır?', type: 'select', required: true, half: true, options: PERIODS.map(([k, l]) => ({ value: String(k), label: l })) },
      { name: 'vatRate', label: 'KDV', type: 'select', half: true, options: rates }, { name: 'deposit', label: 'Depozito (₺)', type: 'number', half: true, hint: 'Bilgi içindir; tahsilatı müşterinin sayfasından girilir.' },
      { name: 'moveStock', label: 'Stoktan düş', type: 'check', hint: 'Programdan önce kiraya verilmiş ürünü kaydediyorsanız kapatın; stok değişmez.' },
      { name: 'note', label: 'Not', type: 'area' },
    ]}
    extra={<p className="muted">Ürün satılabilir stoktan çıkar ama sizin olmaya devam eder; geri alınınca aynı maliyetle stoğa döner. Kirayı faturalamak için bir abonelik kendiliğinden açılır.</p>}
    onSubmit={(v) => send.mutate({ path: '/rentals', body: { ...v, periodMonths: Number(v.periodMonths), vatRate: Number(v.vatRate), dueDay: v.dueDay || null, moveStock: !!v.moveStock } }, { onSuccess: (d) => navigate(`/kiralamalar/${d.rental.id}`, { replace: true }) })} />;
}

export function RentalPage() {
  const { id } = useParams();
  const q = useGet<Detail>(`/rentals/${id}`);
  const mayBill = useMay('abonelik.fatura');
  const me = useGet<Me>('/auth/me').data;
  const [sub, open] = useSub();
  const send = useSend('Kaydedildi');
  const r = q.data?.rental;
  const billing = useGet<SubDetail>(`/subscriptions/${r?.subscriptionId}`, !!r?.subscriptionId);
  if (!q.data || !r) return <Page title="Kiralama" back="/kiralamalar"><Loaded q={q}>{() => null}</Loaded></Page>;
  const d = q.data;
  const close = { onSuccess: () => open(null) };
  if (sub === 'don') return <FormPage title="Ürünü geri al" sub={`${r.no}, ${r.productName}`} submit="Geri al" busy={send.isPending} onClose={() => open(null)} initial={{ date: today() }}
    fields={[{ name: 'date', label: 'Döndüğü gün', type: 'date', required: true, half: true }, { name: 'note', label: 'Durumu', hint: 'Sağlam, hasarlı, eksik parça gibi' }]}
    extra={<p className="muted">{d.movedStock ? 'Ürün çıktığı maliyetle stoğa geri girer.' : 'Bu kiralama stoktan düşülmeden girilmişti; stok değişmez.'} Kira aboneliği biter; faturalanmış dönemler satışlarda kalır.</p>}
    onSubmit={(v) => send.mutate({ path: `/rentals/${r.id}/return`, body: v }, close)} />;
  if (sub === 'duzenle') return <FormPage title="Kiralamayı düzenle" sub={r.no} busy={send.isPending} onClose={() => open(null)} initial={{ dueDay: r.dueDay, serialNo: r.serialNo, deposit: r.deposit, note: d.note }}
    fields={[{ name: 'dueDay', label: 'Planlanan dönüş', type: 'date', half: true }, { name: 'serialNo', label: 'Seri no', half: true }, { name: 'deposit', label: 'Depozito (₺)', type: 'number', half: true }, { name: 'note', label: 'Not', type: 'area' }]}
    extra={<p className="muted">Kira bedeli ve dönemi değişecekse ürünü geri alıp yeni koşullarla yeniden kiraya verin.</p>}
    onSubmit={(v) => send.mutate({ path: `/rentals/${r.id}`, method: 'PUT', body: { ...v, dueDay: v.dueDay || null } }, close)} />;
  const out = r.status === 'OUT';
  return (
    <Page title={`${r.productName}${r.serialNo ? `, ${r.serialNo}` : ''}`} sub={`${r.no}, ${r.customerTitle}`} back="/kiralamalar" action={<>
      <Badge r={r} />
      {out && <button className="btn small" onClick={() => open('don')}>Geri al</button>}
      {mayBill && out && r.subscriptionId && billing.data?.subscription.status === 'ACTIVE' && <ConfirmButton className="btn small primary" label="Kirayı faturala" confirm="Faturala" disabled={send.isPending}
        question={`${day(billing.data.subscription.nextDay)} tarihinden başlayan dönem için ${money(r.price)} (KDV hariç) kira satışı ve fatura taslağı oluşturulacak.`} onConfirm={() => send.mutate({ path: `/subscriptions/${r.subscriptionId}/bill` })} />}</>}>
      <div className="grid main">
        <div className="stack">
          <Card title="Bilgiler" action={out && <button className="btn small" onClick={() => open('duzenle')}>Düzenle</button>}>
            <Facts items={[['Müşteri', <Link key="c" className="link-plain" to={`/musteriler/${r.customerId}`}>{r.customerTitle}</Link>], ['Ürün', <Link key="p" className="link-plain" to={`/stok/${r.productId}`}>{r.productName}</Link>],
              ['Adet', `${num(r.qty)} ${r.unit}`], ['Seri no', r.serialNo], ['Verildi', day(r.startDay)], ['Planlanan dönüş', r.dueDay ? day(r.dueDay) : 'Süresiz'], ['Geri alındı', r.returnedOn && day(r.returnedOn)], ['Dönüş durumu', d.returnNote],
              ['Kira', `${money(r.price)} ${periodName(r.periodMonths).toLocaleLowerCase('tr')}, KDV %${r.vatRate}`], ['Sıradaki fatura', out && r.nextBill && day(r.nextBill)], ['Depozito', r.deposit != null && money(r.deposit)],
              ['Stok', d.movedStock ? (out ? 'Stoktan düşüldü, kirada' : 'Stoğa geri girdi') : 'Stok değişmedi (program öncesi)'], ['Not', d.note && <span className="pre">{d.note}</span>]]} />
            {out && me?.modules.includes('servis') && <div className="actions"><Link className="btn quiet" to={`/cihazlar/yeni?musteri=${r.customerId}&urun=${encodeURIComponent(r.productName)}`}>Servis için cihaz kartı aç</Link></div>}
          </Card>
          <PeriodsCard periods={billing.data?.periods ?? []} busy={send.isPending} onRebill={(p) => send.mutate({ path: `/subscriptions/periods/${p}/rebill` })} />
        </div>
        <RecordSide entity="RENTAL" id={r.id} />
      </div>
    </Page>
  );
}
