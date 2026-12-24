import { useState } from 'react';
import { Link } from 'react-router-dom';
import { useGet } from '../api';
import { Bars, Chart, monthLabel, seriesColor } from '../charts';
import { money, num, T, today } from '../format';
import { Card, Chips, Loaded, Page, Stat, Table } from '../ui';

interface Share { name: string; income: number; cost: number; profit: number }
export interface EarningsData { months: { month: string; income: number; cost: number; expense: number; profit: number }[]; sources: Share[]; customers: Share[]; products: Share[]; expenses: Share[] }

export const lastMonths = (n: number) => { const d = new Date(Number(today().slice(0, 4)), Number(today().slice(5, 7)) - n, 1); return `${d.getFullYear()}-${String(d.getMonth() + 1).padStart(2, '0')}-01`; };
const RANGE = { yil: `${today().slice(0, 4)}-01-01`, uc: lastMonths(3), oniki: lastMonths(12), yirmidort: lastMonths(24) };

export const ProfitChart = ({ months, height }: { months: EarningsData['months']; height?: number }) => (
  <Chart height={height} format={money} series={[{ key: 'p', name: 'Kazanç', color: seriesColor(2) }, { key: 'c', name: 'Ürün maliyeti', color: seriesColor(0) }, { key: 'e', name: 'Gider', color: seriesColor(1) }]}
    data={months.map((m) => ({ label: monthLabel(m.month), title: `${monthLabel(m.month, true)}, gelir ${money(m.income)}`, values: { p: Math.max(0, m.profit), c: m.cost, e: m.expense }, note: m.profit < 0 ? `Zarar ${money(-m.profit)}` : undefined }))} />
);

export function Earnings() {
  const [r, setR] = useState<keyof typeof RANGE>('oniki');
  const [by, setBy] = useState<'customers' | 'products' | 'sources'>('customers');
  const q = useGet<EarningsData>(`/reports/earnings?from=${RANGE[r]}&to=${today()}`);
  return (
    <Page title="Kazanç" sub="Gelir, ürün maliyeti ve giderden sonra kalan" action={<><Link className="btn small" to="/alislar/yeni">Gider gir</Link><button className="btn small" data-view onClick={() => window.print()}>Yazdır</button></>}>
      <Chips value={r} onChange={setR} options={[['uc', 'Son 3 ay'], ['yil', 'Bu yıl'], ['oniki', 'Son 12 ay'], ['yirmidort', 'Son 24 ay']]} />
      <Loaded q={q}>{(d) => {
        const sum = (k: 'income' | 'cost' | 'expense' | 'profit') => d.months.reduce((s, m) => s + m[k], 0);
        const best = [...d.months].sort((a, b) => b.profit - a.profit)[0];
        const name = (s: Share) => (by === 'sources' ? T[s.name] : s.name);
        return <>
          <div className="stats"><Stat label="Kazanç" value={money(sum('profit'))} alert={sum('profit') < 0} hint={sum('income') ? `Gelirin %${Math.round((sum('profit') / sum('income')) * 100)}'i` : undefined} /><Stat label="Gelir" value={money(sum('income'))} hint="Faturalı ve cari satışlar, KDV hariç" /><Stat label="Ürün maliyeti" value={money(sum('cost'))} hint="Satılan ve takılan parçalar" /><Stat label="Gider" value={money(sum('expense'))} hint="Alış ekranından girilir" /><Stat label="En iyi ay" value={best && best.profit > 0 ? monthLabel(best.month, true) : '–'} hint={best && best.profit > 0 && money(best.profit)} /></div>
          <Card title="Aylık kazanç" sub="Sütunun tamamı gelirdir: kazanç, maliyet ve gider olarak bölünür"><ProfitChart months={d.months} height={300} /></Card>
          <div className="grid main">
            <div className="stack"><Chips value={by} onChange={setBy} options={[['customers', 'Müşteriye göre'], ['products', 'Ürüne göre'], ['sources', 'Kaynağa göre']]} />
              <Table rows={d[by]} rowKey={(s) => s.name} csv="kazanc" empty="Bu aralıkta satış yok." columns={[{ head: 'Ad', cell: name, text: name, sort: name }, { head: 'Gelir', num: true, cell: (s) => money(s.income), text: (s) => s.income, sort: (s) => s.income }, { head: 'Maliyet', num: true, cell: (s) => money(s.cost), text: (s) => s.cost, sort: (s) => s.cost }, { head: 'Kazanç', num: true, cell: (s) => <b className={s.profit < 0 ? 'neg' : ''}>{money(s.profit)}</b>, text: (s) => s.profit, sort: (s) => s.profit }, { head: 'Oran', num: true, cell: (s) => (s.income ? `%${num(Math.round((s.profit / s.income) * 100))}` : '–') }]}
                phone={(s) => ({ title: name(s), sub: `Gelir ${money(s.income)}`, right: <span className={s.profit < 0 ? 'neg' : ''}>{money(s.profit)}</span> })} /></div>
            <Card title="Giderler" sub="Türüne göre">{d.expenses.length ? <Bars max={Math.max(...d.expenses.map((e) => e.cost))} format={(v) => num(Math.round(v))} rows={d.expenses.map((e) => ({ key: e.name, label: e.name, value: e.cost }))} /> : <p className="muted">Gider girilmemiş. Kira, yakıt, maaş gibi giderleri Alış gir ekranından ekleyin; yoksa kazanç olduğundan yüksek görünür.</p>}</Card>
          </div>
          <p className="muted">Maaşlar, gider olarak girilmedikçe hesaba katılmaz. Garanti ve sözleşme kapsamında ücretsiz takılan parçaların maliyeti düşülmüştür.</p>
        </>;
      }}</Loaded>
    </Page>
  );
}
